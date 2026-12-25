package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.FlowEditForm;
import com.example.flowoa.dto.FlowStepView;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalFlowRepository;
import com.example.flowoa.repository.ApprovalFlowStepRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class WorkflowService {

    private static final int MAX_STEPS = 6;

    private final ApprovalFlowRepository flowRepository;
    private final ApprovalFlowStepRepository stepRepository;
    private final EmployeeRepository employeeRepository;
    private final AuditService auditService;

    public WorkflowService(ApprovalFlowRepository flowRepository, ApprovalFlowStepRepository stepRepository,
                           EmployeeRepository employeeRepository, AuditService auditService) {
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
    public List<ApprovalFlowStep> findSteps(Long flowId) {
        return stepRepository.findByFlowIdOrderByStepOrderAsc(flowId);
    }

    /**
     * 查询某类申请启用的流程。流程配置命中 Redis 缓存。
     */
    @Cacheable(cacheNames = CacheNames.FLOWS, key = "#type.name()")
    @Transactional(readOnly = true)
    public List<FlowStepView> getStepViews(ApplicationType type) {
        ApprovalFlow flow = getFlow(type);
        List<FlowStepView> views = new ArrayList<>();
        for (ApprovalFlowStep step : stepRepository.findByFlowIdOrderByStepOrderAsc(flow.getId())) {
            views.add(new FlowStepView(step.getStepOrder(), step.getStepName(),
                    step.getApproverRole().name(), step.getApproverRole().getLabel()));
        }
        return views;
    }

    /**
     * 获取提交申请时实际使用的流程步骤，确保流程启用且至少包含一个步骤。
     */
    @Transactional(readOnly = true)
    public List<ApprovalFlowStep> getEnabledSteps(ApplicationType type) {
        ApprovalFlow flow = getFlow(type);
        if (!flow.isEnabled()) {
            throw new BusinessException("「" + type.getLabel() + "」流程已停用，暂不能提交");
        }
        List<ApprovalFlowStep> steps = stepRepository.findByFlowIdOrderByStepOrderAsc(flow.getId());
        if (steps.isEmpty()) {
            throw new BusinessException("「" + type.getLabel() + "」流程尚未配置审批步骤");
        }
        return steps;
    }

    /**
     * 解析部门经理审批人：优先申请人所在部门负责人，其次选择其他启用中的部门经理。
     */
    @Transactional(readOnly = true)
    public Employee resolveManagerApprover(Employee applicant) {
        if (applicant.getDepartment() != null) {
            Employee departmentManager = applicant.getDepartment().getManager();
            if (departmentManager != null && departmentManager.isEnabled()
                    && departmentManager.getRole() == Role.MANAGER
                    && !departmentManager.getId().equals(applicant.getId())) {
                return departmentManager;
            }
        }
        return employeeRepository.findByRoleAndEnabledTrueAndIdNotOrderByIdAsc(Role.MANAGER, applicant.getId())
                .stream().findFirst().orElse(null);
    }

    /**
     * 判断某个审批角色是否存在申请人以外的可用审批人，避免申请提交后无人可审。
     */
    @Transactional(readOnly = true)
    public boolean hasEligibleApprover(Role role, Employee applicant) {
        if (role == Role.MANAGER) {
            return resolveManagerApprover(applicant) != null;
        }
        return employeeRepository.findByRoleAndEnabledTrueOrderByIdAsc(role).stream()
                .anyMatch(employee -> !employee.getId().equals(applicant.getId()));
    }

    /**
     * 激活审批任务时，为部门经理节点分配具体审批人；其他角色节点保持角色池。
     */
    public void prepareTaskApprover(ApprovalTask task, Employee applicant) {
        if (task.getApproverRole() == Role.MANAGER) {
            Employee manager = resolveManagerApprover(applicant);
            if (manager == null) {
                throw new BusinessException("流程节点「" + task.getStepName() + "」暂无可用审批人");
            }
            task.setApprover(manager);
        }
    }

    public FlowEditForm toForm(ApplicationType type) {
        ApprovalFlow flow = getFlow(type);
        FlowEditForm form = new FlowEditForm();
        form.setName(flow.getName());
        form.setDescription(flow.getDescription());
        form.setEnabled(flow.isEnabled());
        StringBuilder builder = new StringBuilder();
        for (ApprovalFlowStep step : stepRepository.findByFlowIdOrderByStepOrderAsc(flow.getId())) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(step.getStepName()).append('|').append(step.getApproverRole().name());
        }
        form.setStepsText(builder.toString());
        return form;
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.FLOWS, allEntries = true)
    public void update(ApplicationType type, FlowEditForm form, Long actorId) {
        List<ParsedStep> parsedSteps = parseSteps(form.getStepsText());
        ApprovalFlow flow = getFlow(type);
        flow.setName(form.getName().trim());
        String description = form.getDescription() == null ? null : form.getDescription().trim();
        flow.setDescription(description == null || description.isEmpty() ? null : description);
        flow.setEnabled(form.isEnabled());
        flowRepository.saveAndFlush(flow);
        Long flowId = flow.getId();

        stepRepository.deleteByFlowId(flowId);
        ApprovalFlow flowReference = flowRepository.getReferenceById(flowId);
        List<ApprovalFlowStep> newSteps = new ArrayList<>();
        for (int i = 0; i < parsedSteps.size(); i++) {
            ParsedStep parsed = parsedSteps.get(i);
            ApprovalFlowStep step = new ApprovalFlowStep();
            step.setFlow(flowReference);
            step.setStepOrder(i + 1);
            step.setStepName(parsed.stepName());
            step.setApproverRole(parsed.role());
            newSteps.add(step);
        }
        stepRepository.saveAll(newSteps);

        Employee actor = employeeRepository.getReferenceById(actorId);
        auditService.record(actor, "更新审批流程", "审批流程", flowId,
                "更新「" + type.getLabel() + "」流程「" + flow.getName() + "」，共 " + newSteps.size() + " 个节点"
                        + (form.isEnabled() ? "，状态：启用" : "，状态：停用"));
    }

    private List<ParsedStep> parseSteps(String stepsText) {
        List<ParsedStep> steps = new ArrayList<>();
        String[] lines = stepsText.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\|", -1);
            if (parts.length != 2) {
                throw new BusinessException("第 " + (i + 1) + " 行格式不正确，请使用「节点名称|角色代码」");
            }
            String stepName = parts[0].trim();
            if (stepName.isEmpty() || stepName.length() > 60) {
                throw new BusinessException("第 " + (i + 1) + " 行节点名称需为 1-60 个字符");
            }
            Role role;
            try {
                role = Role.valueOf(parts[1].trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new BusinessException("第 " + (i + 1) + " 行审批角色无效，可选值：MANAGER、HR、FINANCE、ADMIN");
            }
            if (role == Role.EMPLOYEE) {
                throw new BusinessException("第 " + (i + 1) + " 行审批角色不能是普通员工");
            }
            steps.add(new ParsedStep(stepName, role));
        }
        if (steps.isEmpty()) {
            throw new BusinessException("请配置至少一个审批步骤");
        }
        if (steps.size() > MAX_STEPS) {
            throw new BusinessException("审批步骤最多配置 " + MAX_STEPS + " 个");
        }
        return steps;
    }

    private record ParsedStep(String stepName, Role role) {
    }
}
