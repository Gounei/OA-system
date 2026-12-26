package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.FlowRevision;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.FlowEditForm;
import com.example.flowoa.dto.FlowStepView;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalFlowRepository;
import com.example.flowoa.repository.ApprovalFlowStepRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.FlowRevisionRepository;

@Service
public class WorkflowService {

    private final FlowRevisionRepository revisions;
    private final ApprovalRouting routing;

    private final ApprovalFlowRepository flowRepository;
    private final ApprovalFlowStepRepository stepRepository;
    private final EmployeeRepository employeeRepository;
    private final AuditService auditService;

    public WorkflowService(ApprovalFlowRepository flowRepository, ApprovalFlowStepRepository stepRepository,
                           EmployeeRepository employeeRepository, AuditService auditService,
                           FlowRevisionRepository revisions, ApprovalRouting routing) {
        this.revisions = revisions;
        this.routing = routing;
        this.flowRepository = flowRepository;
        this.stepRepository = stepRepository;
        this.employeeRepository = employeeRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ApprovalFlow> findAll() {
        return flowRepository.findAllByOrderByIdAsc();
    }

    @Transactional(readOnly = true)
    public ApprovalFlow getFlow(ApplicationType type) {
        return flowRepository.findByType(type)
                .orElseThrow(() -> new BusinessException("未找到该申请类型的审批流程"));
    }

    @Transactional(readOnly = true)
    public Map<String, List<ApprovalFlowStep>> stepsByType() {
        return stepRepository.findAllWithFlow().stream()
                .collect(Collectors.groupingBy(step -> step.getFlow().getType().name()));
    }

    /**
     * 查询某类申请启用的流程。流程配置命中 Redis 缓存。
     */
    @Cacheable(cacheNames = CacheNames.FLOWS, key = "'routes:' + #flow.type.name() + ':' + #flow.revision")
    @Transactional(readOnly = true)
    public List<FlowStepView> getStepViews(ApprovalFlow flow) {
        List<FlowStepView> views = new ArrayList<>();
        for (ApprovalFlowStep step : stepRepository.findByFlowIdOrderByStepOrderAsc(flow.getId())) {
            var view = new FlowStepView(step.getStepOrder(), step.getStepName(),
                    step.getApproverRole().name(), step.getApproverRole().getLabel() + (step.isJoint() ? " · 全员会签" : ""));
            view.setRoute(step.getRoute());
            views.add(view);
        }
        return views;
    }

    /**
     * 获取提交申请时实际使用的流程步骤，确保流程启用且至少包含一个步骤。
     */
    private List<ApprovalFlowStep> getEnabledSteps(ApprovalFlow flow) {
        ApplicationType type = flow.getType();
        if (!flow.isEnabled()) {
            throw new BusinessException("「" + type.getLabel() + "」流程已停用，暂不能提交");
        }
        List<ApprovalFlowStep> steps = stepRepository.findByFlowIdOrderByStepOrderAsc(flow.getId());
        if (steps.isEmpty()) {
            throw new BusinessException("「" + type.getLabel() + "」流程尚未配置审批步骤");
        }
        return steps;
    }

    public record MatchedRoute(long revision, LocalDateTime publishedAt, RoutePlan.Selection selected) {}
    public record Trial(String explanation, List<String> nodes) {}
    public record History(FlowRevision revision, List<ApprovalFlowStep> steps) {}

    public List<History> history(Long flowId) {
        return revisions.findTop20ByFlowIdOrderByRevisionDesc(flowId).stream()
                .map(v -> new History(v, v.getStepsText().isBlank() ? List.of() : RoutePlan.parseSteps(v.getStepsText()))).toList();
    }

    @Transactional
    public MatchedRoute route(ApplicationForm form, Employee applicant) {
        // 与发布互斥，保证节点、条件和版本来自同一份配置。
        var flow = flowRepository.readForSubmission(form.getType())
                .orElseThrow(() -> new BusinessException("未找到该申请类型的审批流程"));
        if (form.getFlowRevision() != null && form.getFlowRevision() != flow.getRevision()) {
            throw new BusinessException("流程已更新，请核对最新审批路径后重试");
        }
        var plan = new RoutePlan(flow.getType(), flow.getThresholdValue(), getEnabledSteps(flow));
        var selected = plan.select(form);
        routing.validate(selected.steps(), applicant);
        return new MatchedRoute(flow.getRevision(), flow.getUpdatedAt(), selected);
    }

    @Transactional(readOnly = true)
    public Trial trial(ApplicationType type, FlowEditForm form, Long employeeId, String value) {
        var employee = employeeRepository.findById(employeeId).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("请选择在职申请人"));
        var selection = RoutePlan.parse(type, form).select(value);
        return new Trial(selection.explanation(), routing.validate(selection.steps(), employee));
    }

    @Transactional(readOnly = true)
    public FlowEditForm toForm(ApplicationType type) {
        var flow = getFlow(type);
        var form = new FlowEditForm();
        form.setName(flow.getName());
        form.setDescription(flow.getDescription());
        form.setEnabled(flow.isEnabled());
        form.setThreshold(RoutePlan.number(flow.getThresholdValue()));
        form.setRevision(flow.getRevision());
        form.setStepsText(RoutePlan.encode(stepRepository.findByFlowIdOrderByStepOrderAsc(flow.getId())));
        return form;
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.FLOWS, allEntries = true)
    public void update(ApplicationType type, FlowEditForm form, Long actorId) {
        RoutePlan plan = RoutePlan.parse(type, form);
        var flow = flowRepository.lockByType(type).orElseThrow(() -> new BusinessException("流程不存在"));
        if (form.getRevision() == null || form.getRevision() != flow.getRevision()) {
            throw new BusinessException("流程版本已变更，请刷新后重新编辑");
        }
        if (form.isEnabled()) {
            for (var path : plan.paths()) routing.checkCapacity(path);
        }
        var actor = employeeRepository.findById(actorId).filter(e -> e.isEnabled() && e.getRole() == Role.ADMIN)
                .orElseThrow(() -> new BusinessException("仅管理员可以发布审批流程"));
        Long flowId = flow.getId();
        if (flow.getRevision() == 1) {
            var previous = stepRepository.findByFlowIdOrderByStepOrderAsc(flowId);
            revisions.save(new FlowRevision(flow, RoutePlan.encode(previous), "初始版本"));
        }
        flow.setName(form.getName().strip());
        String description = form.getDescription();
        flow.setDescription(description == null || description.isBlank() ? null : description.strip());
        flow.setEnabled(form.isEnabled());
        flow.setThresholdValue(plan.threshold());
        flow.setRevision(flow.getRevision() + 1);
        flowRepository.saveAndFlush(flow);
        revisions.save(new FlowRevision(flow, RoutePlan.encode(plan.steps()), actor.getFullName()));
        stepRepository.deleteByFlowId(flowId);
        var ref = flowRepository.getReferenceById(flowId);
        plan.steps().forEach(step -> step.setFlow(ref));
        stepRepository.saveAll(plan.steps());
        auditService.record(actor, "更新审批流程", "审批流程", flowId,
                "发布「" + type.getLabel() + "」V" + flow.getRevision() + "，共 " + plan.steps().size() + " 个节点"
                        + (form.isEnabled() ? "，已启用" : "，已停用"));
    }
}
