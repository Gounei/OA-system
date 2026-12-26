package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApprovalDecisionResult;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class ApprovalService {

    private final ApprovalApplicationRepository applicationRepository;
    private final ApprovalTaskRepository taskRepository;
    private final EmployeeRepository employeeRepository;
    private final NotificationService notificationService;
    private final RequestRules rules;
    private final ApprovalRouting routing;
    private final AuditService auditService;

    public ApprovalService(ApprovalApplicationRepository applicationRepository,
                           ApprovalTaskRepository taskRepository,
                           EmployeeRepository employeeRepository,
                           NotificationService notificationService,
                           AuditService auditService, ApprovalRouting routing, RequestRules rules) {
        this.rules = rules;
        this.routing = routing;
        this.applicationRepository = applicationRepository;
        this.taskRepository = taskRepository;
        this.employeeRepository = employeeRepository;
        this.notificationService = notificationService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Page<ApprovalTask> pending(Long userId, int page) {
        Employee actor = getEmployee(userId);
        return taskRepository.findPendingForUser(TaskStatus.PENDING, actor.getId(), actor.getRole(),
                PageRequest.of(Math.max(page, 0), 6));
    }

    @Transactional(readOnly = true)
    public List<String> previewIds(Long userId, Role role) {
        return taskRepository.previewIds(TaskStatus.PENDING, userId, role, PageRequest.of(0, 3))
                .stream().map(String::valueOf).toList();
    }

    @Cacheable(cacheNames = CacheNames.PENDING_COUNTS, key = "#userId")
    @Transactional(readOnly = true)
    public long pendingCount(Long userId) {
        Employee actor = getEmployee(userId);
        return taskRepository.countPendingForUser(TaskStatus.PENDING, actor.getId(), actor.getRole());
    }

    @Transactional(readOnly = true)
    public Page<ApprovalTask> history(Long userId, int page) {
        return taskRepository.findByApproverIdAndStatusIn(userId,
                List.of(TaskStatus.APPROVED, TaskStatus.REJECTED, TaskStatus.RETURNED),
                PageRequest.of(Math.max(page, 0), 8, Sort.by(Sort.Direction.DESC, "handledAt")));
    }

    /**
     * 处理审批任务。整个状态流转在单个事务中完成，并对申请和任务加悲观锁，避免重复审批。
     *
     * @param decision approve、return 或 reject
     */
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.PENDING_COUNTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true)
    })
    public ApprovalDecisionResult decide(Long taskId, Long actorId, String decision, String comment) {
        Long applicationId = taskRepository.findApplicationIdByTaskId(taskId)
                .orElseThrow(() -> new BusinessException("审批任务不存在或已被删除"));
        // 统一按「申请 -> 任务」的顺序加锁，避免与撤回操作相互等待。
        ApprovalApplication application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new BusinessException("申请不存在或已被删除"));
        ApprovalTask task = taskRepository.findByIdForUpdate(taskId)
                .orElseThrow(() -> new BusinessException("审批任务不存在或已被删除"));
        Employee actor = employeeRepository.findById(actorId)
                .orElseThrow(() -> new BusinessException("审批人账号不存在"));

        if (task.getStatus() != TaskStatus.PENDING) {
            throw new BusinessException("该审批任务已处理，请刷新页面查看最新进度");
        }
        if (application.getStatus() != ApplicationStatus.PENDING) {
            throw new BusinessException("该申请已结束，不能继续审批");
        }
        if (application.getApplicant().getId().equals(actorId)) {
            throw new BusinessException("不能审批本人提交的申请");
        }
        if (!routing.mayAct(task, actor)) {
            throw new BusinessException("该审批任务不在您的待办范围内");
        }

        String normalizedComment = comment == null ? "" : comment.trim();
        if (normalizedComment.length() > 500) {
            throw new BusinessException("审批意见不能超过 500 个字符");
        }
        if ("approve".equalsIgnoreCase(decision)) {
            approve(application, task, actor, normalizedComment.isEmpty() ? null : normalizedComment);
            return new ApprovalDecisionResult(application.getId(), true,
                    application.getStatus() != ApplicationStatus.PENDING);
        }
        boolean correction = "return".equalsIgnoreCase(decision);
        if (correction || "reject".equalsIgnoreCase(decision)) {
            if (normalizedComment.isEmpty()) {
                throw new BusinessException(correction ? "请说明需要补正的内容" : "驳回申请时请填写审批意见");
            }
            reject(application, task, actor, normalizedComment, correction);
            return new ApprovalDecisionResult(application.getId(), false, true);
        }
        throw new BusinessException("不支持的审批操作");
    }

    private void approve(ApprovalApplication application, ApprovalTask task, Employee actor, String comment) {
        LocalDateTime now = LocalDateTime.now();
        notificationService.closeTodos(application, null, "已处理");
        task.setStatus(TaskStatus.APPROVED);
        task.setApprover(actor);
        task.setComment(comment);
        task.setHandledAt(now);
        taskRepository.save(task);

        ApprovalTask nextTask = taskRepository
                .findByApplicationIdAndStepOrder(application.getId(), task.getStepOrder() + 1)
                .orElse(null);
        String link = "/applications/" + application.getId();
        String applicantName = application.getApplicantName();

        if (nextTask != null) {
            List<Employee> recipients = routing.assign(nextTask);
            nextTask.setActivatedAt(now);
            nextTask.setStatus(TaskStatus.PENDING);
            taskRepository.save(nextTask);
            application.setCurrentStep(nextTask.getStepOrder());
            applicationRepository.save(application);

            notificationService.notifyEmployee(application.getApplicant(),
                    "审批进度更新：" + application.getTitle(),
                    "您提交的「" + application.getTitle() + "」已通过「" + task.getStepName()
                            + "」审批，正在等待「" + nextTask.getStepName() + "」处理。",
                    NotificationType.APPROVAL, link);
            notificationService.notifyTaskCandidates(recipients,
                    "待办审批：" + applicantName + "的" + application.getType().getLabel(),
                    applicantName + "的「" + application.getTitle() + "」已通过「" + task.getStepName()
                            + "」，当前节点：「" + nextTask.getStepName() + "」，请及时处理。",
                    NotificationType.TODO, link);
            auditService.record(actor, "审批通过", "申请", application.getId(),
                    "通过「" + application.getTitle() + "」的「" + task.getStepName() + "」节点"
                            + (comment == null ? "" : "，审批意见：" + comment));
        } else {
            application.setStatus(ApplicationStatus.APPROVED);
            application.setCurrentStep(application.getTotalSteps());
            application.setCompletedAt(now);
            applicationRepository.save(application);

            notificationService.notifyEmployee(application.getApplicant(),
                    "申请已通过：" + application.getTitle(),
                    "您提交的「" + application.getTitle() + "」已全部审批通过（共 "
                            + application.getTotalSteps() + " 级审批）。",
                    NotificationType.APPROVAL, link);
            auditService.record(actor, "审批通过", "申请", application.getId(),
                    "通过「" + application.getTitle() + "」的「" + task.getStepName()
                            + "」节点，申请审批完成" + (comment == null ? "" : "，审批意见：" + comment));
        }
    }

    private void reject(ApprovalApplication application, ApprovalTask task, Employee actor, String comment,
                        boolean correction) {
        LocalDateTime now = LocalDateTime.now();
        String result = correction ? "退回补正" : "已驳回";
        rules.releaseInvoices(application.getId());
        notificationService.closeTodos(application, null, result);
        task.setStatus(correction ? TaskStatus.RETURNED : TaskStatus.REJECTED);
        task.setApprover(actor);
        task.setComment(comment);
        task.setHandledAt(now);
        taskRepository.save(task);

        for (ApprovalTask other : taskRepository.findByApplicationIdOrderByStepOrderAsc(application.getId())) {
            if (!other.getId().equals(task.getId()) && other.getStatus() == TaskStatus.WAITING) {
                other.setStatus(TaskStatus.CANCELLED);
                other.setHandledAt(now);
                taskRepository.save(other);
            }
        }
        application.setStatus(correction ? ApplicationStatus.RETURNED : ApplicationStatus.REJECTED);
        application.setCompletedAt(now);
        applicationRepository.save(application);

        notificationService.notifyEmployee(application.getApplicant(),
                (correction ? "申请待补正：" : "申请被驳回：") + application.getTitle(),
                "您提交的「" + application.getTitle() + "」在「" + task.getStepName()
                        + "」节点" + result + "，审批意见：" + comment,
                NotificationType.APPROVAL, "/applications/" + application.getId());
        auditService.record(actor, correction ? result : "审批驳回", "申请", application.getId(),
                result + "「" + application.getTitle() + "」的「" + task.getStepName() + "」节点，审批意见：" + comment);
    }

    private Employee getEmployee(Long id) {
        return employeeRepository.findById(id)
                .orElseThrow(() -> new BusinessException("员工账号不存在"));
    }

    @Transactional(readOnly = true)
    public Page<ApprovalTask> pending(Long userId, int page, String keyword) {
        if (keyword.isBlank()) return pending(userId, page);
        var actor = getEmployee(userId);
        return taskRepository.searchPending(TaskStatus.PENDING, userId, actor.getRole(),
                "%" + keyword.strip().toLowerCase(java.util.Locale.ROOT) + "%", PageRequest.of(Math.max(page, 0), 6));
    }
}
