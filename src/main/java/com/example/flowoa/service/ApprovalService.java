package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApprovalDecisionResult;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class ApprovalService {

    private final CounterEvictions counters;
    private final ApprovalApplicationRepository applicationRepository;
    private final ApprovalTaskRepository taskRepository;
    private final EmployeeRepository employeeRepository;
    private final NotificationService notificationService;
    private final RoomBookingService bookings;
    private final SealCustody seals;
    private final ExecutionHandoverService handover;
    private final RequestRules rules;
    private final ApprovalRouting routing;
    private final AuditService auditService;

    public ApprovalService(ApprovalApplicationRepository applicationRepository,
                           ApprovalTaskRepository taskRepository,
                           EmployeeRepository employeeRepository,
                           NotificationService notificationService,
                           AuditService auditService, ApprovalRouting routing, RequestRules rules,
                           CounterEvictions counters, RoomBookingService bookings, SealCustody seals,
                           ExecutionHandoverService handover) {
        this.seals = seals;
        this.handover = handover;
        this.bookings = bookings;
        this.counters = counters;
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

    private Long prepareDecision(Long taskId) {
        var ref = taskRepository.requestForTask(taskId)
                .orElseThrow(() -> new BusinessException("审批任务不存在或已被删除"));
        // 会议终审也会锁定参与人。与停用、取消会议统一为先锁员工，再锁申请和任务。
        if (ref.getCategory() == ApplicationType.SEAL) seals.lockParticipants(ref.getApplicantId());
        if (ref.getBookingGuests() != null) {
            var people = new ArrayList<>(RoomBooking.parseGuestIds(ref.getBookingGuests()));
            people.add(ref.getApplicantId());
            employeeRepository.readCalendarParticipants(people);
        }
        return ref.getApplicationId();
    }

    /**
     * 处理审批任务。整个状态流转在单个事务中完成，并对申请和任务加悲观锁，避免重复审批。
     *
     * @param decision approve、return 或 reject
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ApprovalDecisionResult decide(Long taskId, Long actorId, String decision, String comment) {
        return decide(taskId, actorId, decision, comment, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ApprovalDecisionResult decide(Long taskId, Long actorId, String decision, String comment,
                                         Long expectedApplicationId) {
        Long applicationId = prepareDecision(taskId);
        if (expectedApplicationId != null && !expectedApplicationId.equals(applicationId)) {
            throw new BusinessException("审批任务与当前单据不一致，请重新选择");
        }
        // 统一按「申请 -> 任务」的顺序加锁，避免与撤回操作相互等待。
        ApprovalApplication application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new BusinessException("申请不存在或已被删除"));
        ApprovalTask task = taskRepository.findByIdForUpdate(taskId)
                .orElseThrow(() -> new BusinessException("审批任务不存在或已被删除"));
        Employee actor = employeeRepository.findById(actorId)
                .orElseThrow(() -> new BusinessException("审批人账号不存在"));

        if (task.getStatus() != TaskStatus.PENDING || task.getStepOrder() != application.getCurrentStep()) {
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
            bookings.checkHold(application);
            boolean waiting = approve(application, task, actor, normalizedComment.isEmpty() ? null : normalizedComment);
            var result = new ApprovalDecisionResult(application.getId(), true,
                    application.getStatus() != ApplicationStatus.PENDING);
            result.setWaitingForOthers(waiting);
            return result;
        }
        boolean correction = "return".equalsIgnoreCase(decision);
        if (correction || "reject".equalsIgnoreCase(decision)) {
            if (correction) bookings.checkReturn(application);
            if (normalizedComment.isEmpty()) {
                throw new BusinessException(correction ? "请说明需要补正的内容" : "驳回申请时请填写审批意见");
            }
            reject(application, task, actor, normalizedComment, correction);
            return new ApprovalDecisionResult(application.getId(), false, true);
        }
        throw new BusinessException("不支持的审批操作");
    }

    private void openExecution(ApprovalApplication app) {
        boolean open = rules.needsExecution(app);
        app.setExecutionOpen(open);
        if (!open) return;
        if (app.getType() == ApplicationType.SEAL) seals.assign(app);
        Long owner = app.getExecutionOwnerId() != null ? app.getExecutionOwnerId() : app.getApplicant().getId();
        var handler = employeeRepository.findById(owner).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("当前收货人已停用，请先完成交接"));
        if (!owner.equals(app.getApplicant().getId())) handover.notifyHandler(app, handler);
    }

    private boolean approve(ApprovalApplication application, ApprovalTask task, Employee actor, String comment) {
        LocalDateTime now = LocalDateTime.now();
        routing.pendingRemoved(task);
        task.setStatus(TaskStatus.APPROVED);
        task.setApprover(actor);
        task.setComment(comment);
        task.setHandledAt(now);
        taskRepository.save(task);

        if (task.isJoint() && taskRepository.findByApplicationIdAndStepOrderOrderById(
                application.getId(), task.getStepOrder()).stream().anyMatch(t -> t.getStatus() == TaskStatus.PENDING)) {
            notificationService.closeTodos(application, task.getId(), actor.getId(), "已会签");
            auditService.record(actor, "会签通过", "申请", application.getId(),
                    "通过「" + task.getStepName() + "」，等待其余会签人处理");
            return true;
        }
        notificationService.closeTodos(application, task.getId(), null, "已处理");
        var nextStage = taskRepository.findByApplicationIdAndStepOrderOrderById(application.getId(), task.getStepOrder() + 1);
        String link = "/applications/" + application.getId();
        String applicantName = application.getApplicantName();

        if (!nextStage.isEmpty()) {
            var nextTask = nextStage.getFirst();
            List<Employee> recipients = routing.activate(nextStage, now);
            application.setCurrentStep(nextTask.getStepOrder());
            applicationRepository.save(application);

            notificationService.notifyEmployee(application.getApplicant(),
                    "审批进度更新：" + application.getTitle(),
                    "您提交的「" + application.getTitle() + "」已通过「" + task.getStepName()
                            + "」审批，正在等待「" + nextTask.getStepName() + "」处理。",
                    NotificationType.APPROVAL, link);
            notificationService.notifyTaskCandidates(nextTask, recipients,
                    "待办审批：" + applicantName + "的" + application.getType().getLabel(),
                    applicantName + "的「" + application.getTitle() + "」已通过「" + task.getStepName()
                            + "」，当前节点：「" + nextTask.getStepName() + "」，请及时处理。");
            auditService.record(actor, "审批通过", "申请", application.getId(),
                    "通过「" + application.getTitle() + "」的「" + task.getStepName() + "」节点"
                            + (comment == null ? "" : "，审批意见：" + comment));
        } else {
            // 只在所有审批节点通过后落地会议。场地校验失败时事务回滚，保留待办供退回或驳回。
            if (application.getType() == ApplicationType.ROOM) bookings.confirm(application);
            application.setStatus(ApplicationStatus.APPROVED);
            counters.dashboard(application.getApplicant().getId(), now);
            switch (application.getType()) {
                case PROCUREMENT, SEAL -> openExecution(application);
                default -> { }
            }
            application.setCurrentStep(application.getTotalSteps());
            application.setCompletedAt(now);
            applicationRepository.save(application);

            notificationService.notifyDecision(task,
                    "申请已通过：" + application.getTitle(),
                    "您提交的「" + application.getTitle() + "」已全部审批通过（共 "
                            + application.getTotalSteps() + " 级审批）。");
            auditService.record(actor, "审批通过", "申请", application.getId(),
                    "通过「" + application.getTitle() + "」的「" + task.getStepName()
                            + "」节点，申请审批完成" + (comment == null ? "" : "，审批意见：" + comment));
        }
        return false;
    }

    private void reject(ApprovalApplication application, ApprovalTask task, Employee actor, String comment,
                        boolean correction) {
        LocalDateTime now = LocalDateTime.now();
        String result = correction ? "退回补正" : "已驳回";
        rules.releaseInvoices(application.getId());
        notificationService.closeTodos(application, null, null, result);
        routing.pendingRemoved(task);
        task.setStatus(correction ? TaskStatus.RETURNED : TaskStatus.REJECTED);
        task.setApprover(actor);
        task.setComment(comment);
        task.setHandledAt(now);
        taskRepository.save(task);

        for (ApprovalTask other : taskRepository.findByApplicationIdOrderByStepOrderAsc(application.getId())) {
            if (other.getStatus() == TaskStatus.PENDING || other.getStatus() == TaskStatus.WAITING) {
                routing.pendingRemoved(other);
                other.setStatus(TaskStatus.CANCELLED);
                other.setHandledAt(now);
                taskRepository.save(other);
            }
        }
        application.setStatus(correction ? ApplicationStatus.RETURNED : ApplicationStatus.REJECTED);
        counters.dashboard(application.getApplicant().getId(), now);
        application.setCompletedAt(now);
        applicationRepository.save(application);

        String content = "您提交的「" + application.getTitle() + "」在「" + task.getStepName()
                + "」节点" + result + "，审批意见：" + comment;
        if (correction) {
            notificationService.notifyEmployee(application.getApplicant(), "申请待补正：" + application.getTitle(),
                    content, NotificationType.APPROVAL, "/applications/" + application.getId());
        } else {
            notificationService.notifyDecision(task, "申请被驳回：" + application.getTitle(), content);
        }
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

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long addSigner(Long taskId, Long actorId, Long employeeId, String position, String reason) {
        boolean before = "BEFORE".equals(position);
        if (!before && !"AFTER".equals(position)) throw new BusinessException("请选择前加签或后加签");
        if (reason == null || reason.isBlank() || reason.strip().length() > 300) {
            throw new BusinessException("请填写 1 至 300 字的加签原因");
        }
        var id = prepareDecision(taskId);
        var app = applicationRepository.findByIdForUpdate(id).orElseThrow();
        var task = taskRepository.findByIdForUpdate(taskId).orElseThrow();
        var actor = getEmployee(actorId);
        if (app.getStatus() != ApplicationStatus.PENDING || task.getStatus() != TaskStatus.PENDING
                || task.getStepOrder() != app.getCurrentStep() || !routing.mayAct(task, actor) || task.isExtra()) {
            throw new BusinessException("只有当前原审批节点的审批人可以加签");
        }
        bookings.checkHold(app);
        var chain = taskRepository.findByApplicationIdOrderByStepOrderAsc(id);
        if (chain.stream().filter(ApprovalTask::isExtra).count() >= 6) {
            throw new BusinessException("每份申请最多增加 6 个加签节点");
        }
        var signer = routing.additionalCandidates(task, chain).stream().filter(e -> e.getId().equals(employeeId))
                .findFirst().orElseThrow(() -> new BusinessException("不能选择申请人、已有审批人或后续节点所需的人员"));
        var extra = new ApprovalTask();
        extra.setApplication(app);
        extra.setStepOrder(app.getCurrentStep() + (before ? 0 : 1));
        extra.setApprover(signer);
        extra.setApproverRole(signer.getRole());
        extra.setAddPosition(position);
        extra.setRequestedBy(actor.getFullName());
        extra.setAddReason(reason.strip());
        String action = before ? "前加签" : "后加签";
        extra.setStepName(action + " · " + signer.getFullName());
        extra.setStatus(TaskStatus.WAITING);
        for (var other : chain) {
            if (other.getStepOrder() >= extra.getStepOrder()) other.setStepOrder(other.getStepOrder() + 1);
            if (before && other.getStatus() == TaskStatus.PENDING) {
                routing.pendingRemoved(other);
                other.setStatus(TaskStatus.WAITING);
            }
        }
        app.setTotalSteps(app.getTotalSteps() + 1);
        taskRepository.save(extra);
        if (before) {
            notificationService.closeTodos(app, null, null, "暂缓审批");
            routing.activate(List.of(extra), LocalDateTime.now());
            notificationService.notifyTaskCandidates(extra, List.of(signer), "加签待办：" + app.getTitle(),
                    actor.getFullName() + " 请您先行审批「" + app.getTitle() + "」。");
        }
        notificationService.notifyEmployee(app.getApplicant(), "审批进度更新：" + app.getTitle(),
                actor.getFullName() + " 已为「" + app.getTitle() + "」增加" + action + "节点。",
                NotificationType.APPROVAL, "/applications/" + id);
        auditService.record(actor, action, "申请", id, "原任务 " + taskId + "，加签人 " + signer.getFullName()
                + "，原因 " + reason.strip());
        return id;
    }
}
