package com.example.flowoa.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationDetailView;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.RoomBookingRepository;

import jakarta.persistence.criteria.Predicate;

@Service
public class ApplicationService {

    private static final DateTimeFormatter NUMBER_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final SealCustody seals;
    private final CounterEvictions counters;
    private final ApprovalApplicationRepository applicationRepository;
    private final ApprovalTaskRepository taskRepository;
    private final EmployeeRepository employeeRepository;
    private final WorkflowService workflowService;
    private final NotificationService notificationService;
    private final CopyService copies;
    private final RequestDocuments documents;
    private final RequestRules rules;
    private final ExecutionService execution;
    private final ApprovalRouting routing;
    private final AuditService auditService;
    private final RoomBookingRepository bookings;

    public ApplicationService(ApprovalApplicationRepository applicationRepository,
                              ApprovalTaskRepository taskRepository,
                              EmployeeRepository employeeRepository,
                              WorkflowService workflowService,
                              NotificationService notificationService,
                              AuditService auditService, ApprovalRouting routing,
                              RequestDocuments documents, RequestRules rules, ExecutionService execution, CopyService copies,
                              CounterEvictions counters, RoomBookingRepository bookings, SealCustody seals) {
        this.seals = seals;
        this.bookings = bookings;
        this.counters = counters;
        this.copies = copies;
        this.execution = execution;
        this.documents = documents;
        this.rules = rules;
        this.routing = routing;
        this.applicationRepository = applicationRepository;
        this.taskRepository = taskRepository;
        this.employeeRepository = employeeRepository;
        this.workflowService = workflowService;
        this.notificationService = notificationService;
        this.auditService = auditService;
    }

    /**
     * 提交申请，冻结有效路径和版本，激活首级任务。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long submit(Long applicantId, ApplicationForm form) {
        if (form.getType() == ApplicationType.ROOM) throw new BusinessException("请从会议室预约页面提交申请");
        return submitRequest(applicantId, form);
    }

    // 仅由预约服务在持有人员和会议室锁的同一事务内调用，不接受浏览器传入的审批人数或时段摘要。
    @Transactional(propagation = Propagation.MANDATORY)
    Long submitBooking(Long applicantId, EventForm event, RoomBooking booking) {
        var request = new ApplicationForm();
        request.setSubmissionId(event.getSubmissionId());
        request.setPreviousId(event.getPreviousId());
        request.setFlowRevision(event.getFlowRevision());
        request.setType(ApplicationType.ROOM);
        request.setTitle(booking.getTitle());
        request.setRoomSeats(booking.getSeats());
        request.setReason(booking.summary());
        return submitRequest(applicantId, request);
    }

    private Long submitRequest(Long applicantId, ApplicationForm form) {
        // 同一申请人的请求串行检查提交标识，避免并发重试重复生成任务和通知。
        Employee applicant = form.getType() == ApplicationType.SEAL ? seals.lockParticipants(applicantId)
                : employeeRepository.findByIdForUpdate(applicantId)
                .orElseThrow(() -> new BusinessException("申请人账号不存在"));
        if (!applicant.isEnabled()) {
            throw new BusinessException("当前账号已停用，不能提交申请");
        }
        if (form.getType() == null) {
            throw new BusinessException("请选择申请类型");
        }
        if (form.getPriority() == null) {
            form.setPriority(Priority.NORMAL);
        }
        String data = rules.normalize(form);
        var uploads = documents.uploads(form);
        String fingerprint = documents.fingerprint(form, uploads);
        copies.normalize(form);
        normalizeAndValidate(form);
        String submissionId = form.getSubmissionId() == null ? null : form.getSubmissionId().toString();
        if (submissionId != null) {
            var existing = applicationRepository.findByApplicantIdAndSubmissionId(applicantId, submissionId);
            if (existing.isPresent()) {
                if (sameRequest(existing.get(), form, data, fingerprint)) return existing.get().getId();
                throw new BusinessException("此表单已提交，请从申请中心重新发起");
            }
        } else {
            // 兼容没有提交标识的旧表单。新表单每次打开都携带独立 UUID。
            var retry = applicationRepository.findByApplicantIdAndSubmissionIdIsNullAndCreatedAtAfter(
                    applicantId, LocalDateTime.now().minusSeconds(30)).stream()
                    .filter(app -> sameRequest(app, form, data, fingerprint)).findFirst();
            if (retry.isPresent()) return retry.get().getId();
        }

        rules.checkLinks(form, applicantId);
        var route = workflowService.route(form, applicant);
        List<ApprovalFlowStep> steps = route.selected().steps();

        ApprovalApplication application = new ApprovalApplication();
        application.setSubmissionId(submissionId);
        application.setFlowRevision(route.revision());
        application.setFlowPublishedAt(route.publishedAt());
        application.setRouteNote(route.selected().explanation());
        application.setInitialCopies(copies.signature(form));
        application.setBusinessData(data);
        application.setFileFingerprint(fingerprint);
        application.setPreviousId(form.getPreviousId());
        application.setTripId(form.getTripId());
        application.setType(form.getType());
        application.setTitle(form.getTitle().trim());
        application.setReason(form.getReason().trim());
        application.setAmount(form.getAmount());
        application.setStartDate(form.getStartDate());
        application.setEndDate(form.getEndDate());
        application.setPriority(form.getPriority());
        application.setStatus(ApplicationStatus.PENDING);
        application.setCurrentStep(1);
        application.setTotalSteps(steps.size());
        application.setApplicant(applicant);
        if (form.getType() == ApplicationType.SEAL) seals.assign(application);
        if (form.getType() == ApplicationType.PROCUREMENT) application.setExecutionOwnerId(applicantId);
        LocalDateTime now = LocalDateTime.now();
        application.setSubmittedAt(now);
        applicationRepository.saveAndFlush(application);
        application.setApplicationNo("OA" + NUMBER_DATE.format(application.getCreatedAt())
                + String.format("%05d", application.getId()));
        applicationRepository.save(application);

        rules.reserveInvoices(application.getId(), form);
        documents.publish(applicantId, application.getId(), form, uploads);

        List<ApprovalTask> tasks = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            ApprovalFlowStep step = steps.get(i);
            ApprovalTask task = new ApprovalTask();
            task.setApplication(application);
            task.setStepOrder(i + 1);
            task.setJoint(step.isJoint());
            task.setStepName(step.getStepName());
            task.setApproverRole(step.getApproverRole());
            task.setStatus(TaskStatus.WAITING);
            tasks.add(task);
        }
        ApprovalTask firstTask = tasks.get(0);
        taskRepository.saveAll(tasks);
        List<Employee> recipients = routing.activate(List.of(firstTask), now);
        copies.send(application, applicant, form.getCcIds());
        String title = "待办审批：" + applicant.getFullName() + "的" + application.getType().getLabel();
        String content = applicant.getFullName() + "（" + applicant.getDepartment().getName() + "）提交了「"
                + application.getTitle() + "」，当前节点：" + firstTask.getStepName() + "，请及时处理。";
        notificationService.notifyTaskCandidates(firstTask, recipients, title, content);
        counters.dashboard(applicantId, now);

        auditService.record(applicant, "提交申请", "申请", application.getId(),
                "提交「" + application.getTitle() + "」，类型：" + application.getType().getLabel()
                        + "，共 " + steps.size() + " 级审批");
        return application.getId();
    }

    @Transactional(readOnly = true)
    public Page<ApprovalApplication> search(Long actorId, String scope, ApplicationStatus status,
                                            ApplicationType type, String keyword, LocalDate from, LocalDate to, int page) {
        Employee actor = getEmployee(actorId);
        boolean allScope = "all".equals(scope) && (actor.getRole().isCompanyApplications());
        Specification<ApprovalApplication> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (!allScope) {
                predicates.add(cb.equal(root.get("applicant").get("id"), actorId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (from != null || to != null) {
                // 部分历史申请没有单独记录提交时间，沿用创建时间。
                var submitted = cb.coalesce(root.<LocalDateTime>get("submittedAt"), root.<LocalDateTime>get("createdAt"));
                if (from != null) predicates.add(cb.greaterThanOrEqualTo(submitted, from.atStartOfDay()));
                if (to != null && to.isBefore(LocalDate.of(9999, 12, 31))) {
                    predicates.add(cb.lessThan(submitted, to.plusDays(1).atStartOfDay()));
                }
            }
            if (keyword != null && !keyword.isBlank()) {
                String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT)
                        .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("title")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(root.get("applicationNo"), "")), pattern, '!'),
                        cb.like(cb.lower(root.get("reason")), pattern, '!'),
                        cb.like(cb.lower(root.get("applicantName")), pattern, '!')));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        var request = PageRequest.of(Math.clamp(page, 0, Integer.MAX_VALUE / 8), 8,
                Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        var results = applicationRepository.findAll(specification, request);
        if (results.isEmpty() && results.getTotalPages() > 0) {
            return applicationRepository.findAll(specification, request.withPage(results.getTotalPages() - 1));
        }
        return results;
    }

    /** 工作台、申请列表共用。调用方只传本页已获准查阅的申请。 */
    @Transactional(readOnly = true)
    public Map<Long, ApprovalApplicationRepository.CurrentStep> currentSteps(List<ApprovalApplication> applications) {
        var ids = applications.stream().filter(a -> a.getStatus() == ApplicationStatus.PENDING)
                .map(ApprovalApplication::getId).toList();
        if (ids.isEmpty()) return Map.of();
        Map<Long, ApprovalApplicationRepository.CurrentStep> stages = new HashMap<>();
        applicationRepository.currentSteps(ids).forEach(step -> stages.put(step.getApplicationId(), step));
        return stages;
    }

    @Transactional(readOnly = true)
    public ApplicationDetailView detail(Long applicationId, Long actorId) {
        Employee actor = getEmployee(actorId);
        ApprovalApplication application = applicationRepository.findDetailedById(applicationId)
                .orElseThrow(() -> new BusinessException("申请不存在或已被删除"));
        List<ApprovalTask> tasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);

        boolean applicant = application.getApplicant().getId().equals(actorId);
        boolean privileged = actor.getRole().isCompanyApplications();
        // 尚未激活或已取消的节点不授予查看权限；已处理节点的审批人仍可回看申请。
        boolean involved = tasks.stream()
                .filter(task -> task.getStatus() != TaskStatus.WAITING && task.getStatus() != TaskStatus.CANCELLED)
                .anyMatch(task -> isCandidate(task, actor, false));
        boolean custodian = execution.canStamp(application, actor);
        if (!applicant && !privileged && !involved && !custodian && !execution.canReceive(application, actor)) {
            throw new BusinessException("您没有查看该申请的权限");
        }

        ApplicationDetailView view = new ApplicationDetailView();
        view.setApplication(application);
        view.setTasks(tasks);
        // 角色汇总、管理查阅、历史经办不自动获得材料下载权。
        Long actionable = tasks.stream().filter(task -> task.getStatus() == TaskStatus.PENDING)
                .filter(task -> routing.mayAct(task, actor)).map(ApprovalTask::getId).findFirst().orElse(null);
        boolean permitted = switch (application.getType()) {
            case EXPENSE -> actor.getRole() == Role.FINANCE;
            case LEAVE -> actor.getRole() == Role.HR;
            case TRIP, PROCUREMENT, SEAL, ROOM -> true;
        };
        view.setCanReadFiles(applicant || custodian || (actionable != null && permitted));
        view.setCanWithdraw(applicant && application.getStatus() == ApplicationStatus.PENDING);
        view.setRejectedTask(tasks.stream()
                .filter(task -> task.getStatus() == TaskStatus.REJECTED || task.getStatus() == TaskStatus.RETURNED
                        || (application.getStatus() == ApplicationStatus.RETURNED
                            && task.getStatus() == TaskStatus.CANCELLED && task.getComment() != null))
                .findFirst().orElse(null));

        if (application.getStatus() == ApplicationStatus.PENDING) {
            view.setActionableTaskId(actionable);
        }
        return view;
    }

    /**
     * 撤回本人审批中的申请，尚未开始的节点一并取消。
     */
    @Transactional
    public void withdraw(Long applicationId, Long actorId) {
        ApprovalApplication application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new BusinessException("申请不存在或已被删除"));
        if (!application.getApplicant().getId().equals(actorId)) {
            throw new BusinessException("只有申请人本人可以撤回申请");
        }
        if (application.getStatus() != ApplicationStatus.PENDING) {
            throw new BusinessException("只有审批中的申请可以撤回");
        }
        withdraw(application, application.getApplicant(), "撤回申请「" + application.getTitle() + "」");
    }

    /** 停用、取消会议和手动撤回共用同一套节点与通知清理。调用方已锁定申请人。 */
    @Transactional(propagation = Propagation.MANDATORY)
    void withdrawRoomRequests(List<Long> ids, Employee actor, String reason) {
        for (Long id : ids) {
            applicationRepository.findByIdForUpdate(id)
                    .filter(a -> a.getType() == ApplicationType.ROOM && a.getStatus() == ApplicationStatus.PENDING)
                    .ifPresent(a -> withdraw(a, actor, reason));
        }
    }

    /** 参会人停用时在同一事务退回预约。保留原名单供追溯，不代替审批人表决。 */
    @Transactional(propagation = Propagation.MANDATORY)
    void returnGuestBookings(List<Long> ids, Employee actor) {
        String reason = "有参会人已停用，本次预留已释放。请核对参会名单后重新提交。";
        for (var id : ids) {
            var app = applicationRepository.findByIdForUpdate(id).orElseThrow();
            if (app.getType() != ApplicationType.ROOM || app.getStatus() != ApplicationStatus.PENDING) continue;
            closeRequest(app, ApplicationStatus.RETURNED, reason);
            notificationService.notifyEmployee(app.getApplicant(), "预约待补正：" + app.getTitle(), reason,
                    NotificationType.APPROVAL, "/applications/" + id);
            auditService.record(actor, "退回补正", "申请", id, "参会人停用，系统自动退回预约");
        }
    }

    private void withdraw(ApprovalApplication application, Employee actor, String reason) {
        closeRequest(application, ApplicationStatus.WITHDRAWN, null);
        auditService.record(actor, "撤回申请", "申请", application.getId(), reason);
    }

    private void closeRequest(ApprovalApplication application, ApplicationStatus status, String feedback) {
        var now = LocalDateTime.now();
        for (var task : taskRepository.findByApplicationIdOrderByStepOrderAsc(application.getId())) {
            if (task.getStatus() == TaskStatus.PENDING || task.getStatus() == TaskStatus.WAITING) {
                routing.pendingRemoved(task);
                if (task.getStatus() == TaskStatus.PENDING && feedback != null) {
                    task.setComment(feedback);
                    feedback = null;
                }
                task.setStatus(TaskStatus.CANCELLED);
                task.setHandledAt(now);
            }
        }
        notificationService.closeTodos(application, null, null, status == ApplicationStatus.RETURNED ? "退回补正" : "已撤回");
        rules.releaseInvoices(application.getId());
        application.setStatus(status);
        application.setCompletedAt(now);
        counters.dashboard(application.getApplicant().getId(), now);
        applicationRepository.save(application);
    }

    private boolean sameRequest(ApprovalApplication app, ApplicationForm form, String data, String fingerprint) {
        return app.getType() == form.getType() && app.getPriority() == form.getPriority()
                && app.getTitle().equals(form.getTitle().trim()) && app.getReason().equals(form.getReason().trim())
                && Objects.equals(app.getInitialCopies(), copies.signature(form))
                && Objects.equals(app.getPreviousId(), form.getPreviousId())
                && Objects.equals(app.getTripId(), form.getTripId())
                && Objects.equals(app.getBusinessData() == null ? documents.encode(documents.decode(null)) : app.getBusinessData(), data)
                && Objects.equals(app.getFileFingerprint(), fingerprint)
                && Objects.equals(app.getAmount(), form.getAmount())
                && Objects.equals(app.getStartDate(), form.getStartDate())
                && Objects.equals(app.getEndDate(), form.getEndDate());
    }

    private void normalizeAndValidate(ApplicationForm form) {
        // 会议主题已通过日历的长度校验，允许沿用简短的会议名称。
        boolean room = form.getType() == ApplicationType.ROOM;
        if (form.getTitle() == null || form.getTitle().trim().length() < (room ? 1 : 2)
                || form.getTitle().trim().length() > 120) {
            throw new BusinessException("申请标题长度需在 2-120 个字符之间");
        }
        if (form.getReason() == null || form.getReason().trim().length() < 5
                || form.getReason().trim().length() > 2000) {
            throw new BusinessException("申请事由长度需在 5-2000 个字符之间");
        }
        ApplicationType type = form.getType();
        if (type.requiresAmount()) {
            if (form.getAmount() == null || form.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException("请填写大于 0 的申请金额");
            }
            if (form.getAmount().compareTo(new BigDecimal("9999999999.99")) > 0) {
                throw new BusinessException("申请金额超出上限");
            }
            if (form.getAmount().stripTrailingZeros().scale() > 2) {
                throw new BusinessException("申请金额最多保留两位小数");
            }
            form.setAmount(form.getAmount().setScale(2, RoundingMode.UNNECESSARY));
            form.setStartDate(null);
            form.setEndDate(null);
        } else if (type.requiresPeriod()) {
            LocalDate start = form.getStartDate();
            LocalDate end = form.getEndDate();
            if (start == null || end == null) {
                throw new BusinessException("请选择开始日期和结束日期");
            }
            if (end.isBefore(start)) {
                throw new BusinessException("结束日期不能早于开始日期");
            }
            long days = ChronoUnit.DAYS.between(start, end) + 1;
            if (days > type.getMaxDays()) {
                throw new BusinessException("单次" + type.getLabel() + "不能超过 " + type.getMaxDays() + " 天");
            }
            form.setAmount(null);
        } else {
            form.setAmount(null);
            form.setStartDate(null);
            form.setEndDate(null);
        }
    }

    /**
     * 判断当前员工是否为某审批任务的候选人。
     *
     * @param actionable 为 true 时，申请人本人不能审批自己的申请
     */
    public boolean isCandidate(ApprovalTask task, Employee actor, boolean actionable) {
        if (actionable) return routing.mayAct(task, actor);
        if (task.getStatus() == TaskStatus.PENDING) return routing.mayAct(task, actor);
        if (task.getApprover() != null) {
            return task.getApprover().getId().equals(actor.getId());
        }
        return false;
    }

    private Employee getEmployee(Long id) {
        return employeeRepository.findById(id)
                .orElseThrow(() -> new BusinessException("员工账号不存在"));
    }

    @Transactional
    public void remind(Long id, Long owner, Long taskId) {
        var app = applicationRepository.findByIdForUpdate(id)
                .filter(a -> a.getApplicant().getId().equals(owner) && a.getStatus() == ApplicationStatus.PENDING)
                .orElseThrow(() -> new BusinessException("只能催办本人审批中的申请"));
        if (app.getType() == ApplicationType.ROOM) {
            var booking = bookings.findById(id).orElseThrow(() -> new BusinessException("未找到预约记录"));
            String problem = booking.holdError(LocalDateTime.now());
            if (problem != null) throw new BusinessException(problem + "，无法催办");
        }
        var task = taskRepository.findByIdForUpdate(taskId)
                .filter(t -> t.getApplication().getId().equals(id) && t.getStatus() == TaskStatus.PENDING)
                .orElseThrow(() -> new BusinessException("当前节点已变更，请刷新页面"));
        LocalDateTime now = LocalDateTime.now();
        if (task.getRemindedAt() != null && task.getRemindedAt().plusMinutes(30).isAfter(now)) {
            throw new BusinessException("已发送提醒，30 分钟内无需重复催办");
        }
        var recipients = new ArrayList<Employee>();
        for (var pending : taskRepository.findByApplicationIdAndStepOrderOrderById(id, task.getStepOrder())) {
            if (pending.getStatus() == TaskStatus.PENDING) {
                recipients.addAll(routing.assign(pending));
                pending.setRemindedAt(now);
            }
        }
        notificationService.notifyTaskCandidates(task, recipients, "催办提醒：" + app.getTitle(),
                app.getApplicantName() + " 提醒您处理「" + task.getStepName() + "」。");
        auditService.record(app.getApplicant(), "催办", "申请", id, "提醒处理「" + task.getStepName() + "」");
    }
}
