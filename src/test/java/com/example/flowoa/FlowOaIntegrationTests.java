package com.example.flowoa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import com.example.flowoa.service.WorkflowService;
import org.springframework.test.context.ActiveProfiles;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.ApprovalDecisionResult;
import com.example.flowoa.dto.EmployeeForm;
import com.example.flowoa.dto.EmployeeEdit;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.MeetingSubmissionService;
import com.example.flowoa.service.NotificationService;

// 并发提交需要真实提交事务，不能把留下的待办带入其他测试的首页和审批队列。
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:flowoa-integration;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class FlowOaIntegrationTests {

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private MeetingSubmissionService meetings;

    @Autowired
    private MeetingRoomRepository rooms;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private EmployeeService employeeService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private EmployeeRepository employeeRepository;

    @Autowired
    private ApprovalApplicationRepository applicationRepository;

    @Autowired
    private ApprovalTaskRepository taskRepository;

    @Test
    void leaveApplicationFlowsThroughManagerAndHrWithNotifications() {
        Employee applicant = user("zhangwei");
        Employee manager = user("manager");
        Employee hr = user("hr");

        String title = "集成测试年假申请";
        ApplicationForm form = baseForm(ApplicationType.LEAVE, title);
        form.setStartDate(LocalDate.now().plusDays(30));
        form.setEndDate(form.getStartDate().plusDays(2));

        Long applicationId = applicationService.submit(applicant.getId(), form);
        ApprovalApplication application = applicationRepository.findDetailedById(applicationId).orElseThrow();
        assertTrue(application.getApplicationNo().startsWith("OA"));
        assertEquals(ApplicationStatus.PENDING, application.getStatus());
        assertEquals(2, application.getTotalSteps());
        assertEquals(1, application.getCurrentStep());
        assertNotNull(application.getSubmittedAt());

        List<ApprovalTask> tasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(2, tasks.size());
        assertEquals(TaskStatus.PENDING, tasks.get(0).getStatus());
        assertEquals(manager.getId(), tasks.get(0).getApprover().getId(), "技术部员工的一级审批人应匹配技术部经理");
        assertEquals(TaskStatus.WAITING, tasks.get(1).getStatus());
        assertNull(tasks.get(1).getApprover());
        assertEquals(Role.HR, tasks.get(1).getApproverRole());

        // 无关员工和未到节点的财务专员都不能查看这份申请。
        assertThrows(BusinessException.class, () -> applicationService.detail(applicationId, user("lina").getId()));
        assertThrows(BusinessException.class, () -> applicationService.detail(applicationId, user("finance").getId()));
        assertEquals(applicationId, applicationService.detail(applicationId, applicant.getId()).getApplication().getId());

        ApprovalDecisionResult firstResult = approvalService.decide(tasks.get(0).getId(), manager.getId(), "approve", "同意休假");
        assertTrue(firstResult.isApproved());
        assertFalse(firstResult.isFinished());

        ApprovalApplication afterFirst = applicationRepository.findById(applicationId).orElseThrow();
        assertEquals(ApplicationStatus.PENDING, afterFirst.getStatus());
        assertEquals(2, afterFirst.getCurrentStep());
        List<ApprovalTask> afterFirstTasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(TaskStatus.APPROVED, afterFirstTasks.get(0).getStatus());
        assertEquals(manager.getId(), afterFirstTasks.get(0).getApprover().getId());
        assertEquals(TaskStatus.PENDING, afterFirstTasks.get(1).getStatus());

        ApprovalDecisionResult secondResult = approvalService.decide(afterFirstTasks.get(1).getId(), hr.getId(), "approve", "年假余额核验通过");
        assertTrue(secondResult.isApproved());
        assertTrue(secondResult.isFinished());

        ApprovalApplication finished = applicationRepository.findById(applicationId).orElseThrow();
        assertEquals(ApplicationStatus.APPROVED, finished.getStatus());
        assertNotNull(finished.getCompletedAt());
        List<ApprovalTask> finishedTasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(List.of(TaskStatus.APPROVED, TaskStatus.APPROVED),
                finishedTasks.stream().map(ApprovalTask::getStatus).toList());

        assertTrue(notificationService.page(applicant.getId(), false, 0).getContent().stream()
                .anyMatch(notification -> notification.getTitle().contains(title)));
        assertTrue(notificationService.page(manager.getId(), false, 0).getContent().stream()
                .anyMatch(notification -> notification.getContent().contains(title) && notification.isRead()));
    }

    @Test
    void rejectRequiresCommentAndCancelsRemainingNodes() {
        Employee applicant = user("zhangwei");
        Employee manager = user("manager");
        ApplicationForm form = baseForm(ApplicationType.EXPENSE, "集成测试费用报销");
        form.setAmount(new BigDecimal("256.80"));

        Long applicationId = applicationService.submit(applicant.getId(), form);
        List<ApprovalTask> tasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(2, tasks.size());

        BusinessException emptyComment = assertThrows(BusinessException.class,
                () -> approvalService.decide(tasks.get(0).getId(), manager.getId(), "reject", "   "));
        assertTrue(emptyComment.getMessage().contains("驳回"));

        assertThrows(BusinessException.class,
                () -> approvalService.decide(tasks.get(0).getId(), user("finance").getId(), "approve", "越权通过"));

        ApprovalDecisionResult result = approvalService.decide(tasks.get(0).getId(), manager.getId(), "reject", "票据不完整");
        assertFalse(result.isApproved());
        assertTrue(result.isFinished());

        ApprovalApplication rejected = applicationRepository.findById(applicationId).orElseThrow();
        assertEquals(ApplicationStatus.REJECTED, rejected.getStatus());
        assertNotNull(rejected.getCompletedAt());
        List<ApprovalTask> rejectedTasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(TaskStatus.REJECTED, rejectedTasks.get(0).getStatus());
        assertEquals("票据不完整", rejectedTasks.get(0).getComment());
        assertEquals(TaskStatus.CANCELLED, rejectedTasks.get(1).getStatus());
        assertFalse(approvalService.pending(user("finance").getId(), 0).getContent().stream()
                .anyMatch(task -> task.getApplication().getId().equals(applicationId)));
    }

    @Test
    void applicantCannotApproveOwnApplication() {
        Employee manager = user("manager");
        ApplicationForm form = baseForm(ApplicationType.LEAVE, "部门经理本人年假申请");
        form.setStartDate(LocalDate.now().plusDays(45));
        form.setEndDate(form.getStartDate().plusDays(1));

        Long applicationId = applicationService.submit(manager.getId(), form);
        List<ApprovalTask> tasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(2, tasks.size(), "请假申请仍应为两级审批");
        assertEquals(user("manager2").getId(), tasks.get(0).getApprover().getId(),
                "申请人本人是部门经理时，应由指定代理经理接手");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> approvalService.decide(tasks.get(0).getId(), manager.getId(), "approve", "自批"));
        assertTrue(exception.getMessage().contains("不能审批本人"));
        assertEquals(TaskStatus.PENDING, taskRepository.findById(tasks.get(0).getId()).orElseThrow().getStatus());
    }

    @Test
    void withdrawCancelsTasksAndBlocksFurtherApproval() {
        Employee applicant = user("lina");
        Employee manager2 = user("manager2");
        ApplicationForm form = baseForm(ApplicationType.TRIP, "集成测试出差申请");
        form.setStartDate(LocalDate.now().plusDays(20));
        form.setEndDate(form.getStartDate().plusDays(2));

        Long applicationId = applicationService.submit(applicant.getId(), form);
        List<ApprovalTask> tasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(2, tasks.size());
        assertEquals(manager2.getId(), tasks.get(0).getApprover().getId(), "市场部员工的一级审批人应匹配市场部经理");

        long unread = notificationService.unreadCount(manager2.getId());
        applicationService.withdraw(applicationId, applicant.getId());
        assertEquals(unread - 1, notificationService.unreadCount(manager2.getId()));
        assertTrue(notificationService.page(manager2.getId(), false, 0).stream()
                .anyMatch(n -> n.getTitle().startsWith("已撤回") && n.isRead() && n.getLink() == null));
        assertThrows(BusinessException.class, () -> applicationService.detail(applicationId, manager2.getId()));
        ApprovalApplication withdrawn = applicationRepository.findById(applicationId).orElseThrow();
        assertEquals(ApplicationStatus.WITHDRAWN, withdrawn.getStatus());
        assertNotNull(withdrawn.getCompletedAt());
        assertTrue(taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId).stream()
                .allMatch(task -> task.getStatus() == TaskStatus.CANCELLED));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> approvalService.decide(tasks.get(0).getId(), manager2.getId(), "approve", "撤回后审批"));
        assertTrue(exception.getMessage().contains("已处理"));
        assertThrows(BusinessException.class, () -> applicationService.withdraw(applicationId, applicant.getId()));
    }

    @Test
    void hrCanSubmitLeaveAndAnotherHrCompletesRolePoolReview() {
        Employee hr = user("hr");
        Employee hr2 = user("hr2");
        Employee manager = user("manager");
        ApplicationForm form = baseForm(ApplicationType.LEAVE, "人事专员本人年假申请");
        form.setStartDate(LocalDate.now().plusDays(60));
        form.setEndDate(form.getStartDate().plusDays(1));

        Long applicationId = applicationService.submit(hr.getId(), form);
        List<ApprovalTask> tasks = taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId);
        assertEquals(2, tasks.size());
        assertEquals(manager.getId(), tasks.get(0).getApprover().getId(),
                "人事部已指定经理");
        assertNull(tasks.get(1).getApprover(), "人事复核节点应保持角色池，由 hr / hr2 共同候选");

        approvalService.decide(tasks.get(0).getId(), manager.getId(), "approve", "同意");
        BusinessException selfApproval = assertThrows(BusinessException.class,
                () -> approvalService.decide(tasks.get(1).getId(), hr.getId(), "approve", "自批"));
        assertTrue(selfApproval.getMessage().contains("不能审批本人"));

        ApprovalDecisionResult result = approvalService.decide(tasks.get(1).getId(), hr2.getId(), "approve", "人事复核通过");
        assertTrue(result.isApproved());
        assertTrue(result.isFinished());
        assertEquals(ApplicationStatus.APPROVED, applicationRepository.findById(applicationId).orElseThrow().getStatus());
    }

    @Test
    void adminAccountCannotBeManagedByHr() {
        Employee admin = user("admin");
        Employee hr = user("hr");

        var form = new EmployeeEdit.Profile("被越权修改的名字", admin.getEmail(), admin.getPhone(), admin.getRevision());
        BusinessException updateError = assertThrows(BusinessException.class,
                () -> employeeService.updateProfile(admin.getId(), form, hr.getId()));
        assertTrue(updateError.getMessage().contains("系统管理员"));

        assertThrows(BusinessException.class, () -> employeeService.toggleEnabled(admin.getId(), hr.getId()));
        assertThrows(BusinessException.class, () -> employeeService.resetPassword(admin.getId(), hr.getId()));

        EmployeeForm newAdmin = new EmployeeForm();
        newAdmin.setUsername("illegal_admin_" + System.nanoTime());
        newAdmin.setFullName("越权管理员");
        newAdmin.setEmail("illegal_admin_" + System.nanoTime() + "@flowoa.local");
        newAdmin.setPosition("测试");
        newAdmin.setRole(Role.ADMIN);
        newAdmin.setDepartmentId(user("hr").getDepartment().getId());
        newAdmin.setEnabled(true);
        newAdmin.setPassword("abc12345");
        newAdmin.setConfirmPassword("abc12345");
        assertThrows(BusinessException.class, () -> employeeService.create(newAdmin, hr.getId()));
    }

    @Test
    void employeeCreationAndPasswordChangeWork() {
        String suffix = String.valueOf(System.nanoTime()).substring(8);
        Employee hr = user("hr");
        EmployeeForm form = new EmployeeForm();
        form.setUsername("test_user_" + suffix);
        form.setFullName("测试员工");
        form.setEmail("test_user_" + suffix + "@flowoa.local");
        form.setPhone("13900000000");
        form.setPosition("测试工程师");
        form.setRole(Role.EMPLOYEE);
        form.setDepartmentId(user("zhangwei").getDepartment().getId());
        form.setEnabled(true);
        form.setPassword("abc12345");
        form.setConfirmPassword("abc12345");

        Long id = employeeService.create(form, hr.getId());
        Employee created = employeeRepository.findById(id).orElseThrow();
        assertEquals("EMP" + String.format("%04d", id), created.getEmployeeNo());
        assertTrue(created.isEnabled());
        assertEquals(Role.EMPLOYEE, created.getRole());

        com.example.flowoa.dto.ChangePasswordForm change = new com.example.flowoa.dto.ChangePasswordForm();
        change.setCurrentPassword("abc12345");
        change.setNewPassword("newpass123");
        change.setConfirmPassword("newpass123");
        employeeService.changePassword(id, change);

        com.example.flowoa.dto.ChangePasswordForm wrong = new com.example.flowoa.dto.ChangePasswordForm();
        wrong.setCurrentPassword("abc12345");
        wrong.setNewPassword("another123");
        wrong.setConfirmPassword("another123");
        assertThrows(BusinessException.class, () -> employeeService.changePassword(id, wrong));
        // 该账号的操作已写入审计日志，测试中保留记录以验证审计外键完整，不再物理删除。
    }

    @Test
    void inclusiveDayLimitsAcrossMonthsYearsAndLeapDay() {
        Long id = user("zhangwei").getId();
        for (ApplicationType type : List.of(ApplicationType.LEAVE, ApplicationType.TRIP)) {
            int limit = type == ApplicationType.LEAVE ? 365 : 180;
            for (LocalDate start : List.of(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31))) {
                ApplicationForm form = baseForm(type, "自然日边界");
                form.setStartDate(start);
                form.setEndDate(start.plusDays(limit));
                assertTrue(assertThrows(BusinessException.class, () -> applicationService.submit(id, form))
                        .getMessage().contains(limit + " 天"));
                form.setEndDate(start.plusDays(limit - 1));
                assertNotNull(applicationService.submit(id, form));
            }
        }
    }

    @Test
    void concurrentRetriesCreateOneWorkflowButFreshFormCanRepeatAmount() throws Exception {
        Long id = user("zhangwei").getId();
        UUID key = UUID.randomUUID();
        long before = notificationService.unreadCount(user("manager").getId());
        long saved;
        try (var workers = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<Long> request = () -> {
                ApplicationForm form = expense(key);
                start.await();
                return applicationService.submit(id, form);
            };
            var first = workers.submit(request);
            var second = workers.submit(request);
            start.countDown();
            saved = first.get();
            assertEquals(saved, second.get());
        }
        assertEquals(2, taskRepository.findByApplicationIdOrderByStepOrderAsc(saved).size());
        assertEquals(before + 1, notificationService.unreadCount(user("manager").getId()));
        assertTrue(saved != applicationService.submit(id, expense(UUID.randomUUID())));
        assertEquals(applicationService.submit(id, expense(null)), applicationService.submit(id, expense(null)));
    }

    private ApplicationForm expense(UUID key) {
        ApplicationForm form = baseForm(ApplicationType.EXPENSE, "相同报销重试");
        form.setSubmissionId(key);
        form.setAmount(new BigDecimal("356.00"));
        return form;
    }

    @Test
    @Transactional
    void managerHandoverClosesOldNoticeAndAlertsOnlyDesignatedDelegate() {
        Employee manager = user("manager");
        Employee delegate = user("manager2");
        Long id = applicationService.submit(user("zhangwei").getId(), expense(UUID.randomUUID()));
        long before = notificationService.unreadCount(delegate.getId());
        employeeService.toggleEnabled(manager.getId(), user("admin").getId());
        assertEquals(delegate.getId(), taskRepository.findByApplicationIdOrderByStepOrderAsc(id)
                .get(0).getApprover().getId());
        assertTrue(notificationService.unreadCount(delegate.getId()) > before);
        assertTrue(notificationService.page(delegate.getId(), true, 0).stream()
                .anyMatch(n -> ("/applications/" + id).equals(n.getLink())));
        assertTrue(notificationService.page(manager.getId(), true, 0).stream()
                .noneMatch(n -> ("/applications/" + id).equals(n.getLink())));
        assertThrows(BusinessException.class, () -> employeeService.toggleEnabled(delegate.getId(), user("admin").getId()));
    }

    @Test
    void unavailableNextRoleDoesNotAdvanceOrConsumeCurrentTodo() {
        var form = baseForm(ApplicationType.LEAVE, "复核人中途停用");
        form.setStartDate(LocalDate.now());
        form.setEndDate(LocalDate.now());
        Long id = applicationService.submit(user("zhangwei").getId(), form);
        var first = taskRepository.findByApplicationIdOrderByStepOrderAsc(id).get(0);
        Long admin = user("admin").getId();
        Long manager = user("manager").getId();
        Long hr = user("hr").getId();
        Long backup = user("hr2").getId();
        long before = notificationService.unreadCount(manager);
        try {
            employeeService.toggleEnabled(hr, admin);
            var preview = employeeService.approvalPreview(backup, admin);
            assertTrue(preview.blocked() > 0);
            assertTrue(preview.message().contains("人事"));
            assertThrows(BusinessException.class, () -> employeeService.toggleEnabled(backup, admin));
            assertTrue(user("hr2").isEnabled());
            // 模拟绕过 OA 的外部停用，仍须在审批时拦截且保留原待办。
            var disabled = user("hr2");
            disabled.setEnabled(false);
            employeeRepository.saveAndFlush(disabled);
            assertThrows(BusinessException.class, () -> approvalService.decide(first.getId(), manager, "approve", ""));
            assertEquals(before, notificationService.unreadCount(manager));
            assertEquals(TaskStatus.PENDING, taskRepository.findById(first.getId()).orElseThrow().getStatus());
            employeeService.toggleEnabled(hr, admin);
            approvalService.decide(first.getId(), manager, "approve", "");
            assertEquals(2, applicationRepository.findById(id).orElseThrow().getCurrentStep());
        } finally {
            if (!user("hr").isEnabled()) employeeService.toggleEnabled(hr, admin);
            if (!user("hr2").isEnabled()) employeeService.toggleEnabled(backup, admin);
            applicationService.withdraw(id, user("zhangwei").getId());
        }
    }

    @Test
    @Transactional
    void repeatManagerStepUsesNamedDelegateAndRejectsSameActor(@Autowired WorkflowService flows) {
        var config = flows.toForm(ApplicationType.SEAL);
        config.setStepsText("初审|MANAGER\n复核|MANAGER");
        flows.update(ApplicationType.SEAL, config, user("admin").getId());
        Long id = applicationService.submit(user("zhangwei").getId(), baseForm(ApplicationType.SEAL, "连续审批"));
        var steps = taskRepository.findByApplicationIdOrderByStepOrderAsc(id);
        Long first = user("manager").getId();
        approvalService.decide(steps.get(0).getId(), first, "approve", "");
        assertEquals(user("manager2").getId(), steps.get(1).getApprover().getId());
        assertThrows(BusinessException.class, () -> approvalService.decide(steps.get(1).getId(), first, "approve", ""));
    }

    @Test
    @Transactional
    void repeatRolePoolExcludesPreviousApproverFromCountListAndDecision(@Autowired WorkflowService flows) {
        var config = flows.toForm(ApplicationType.SEAL);
        config.setStepsText("初审|HR\n复核|HR");
        flows.update(ApplicationType.SEAL, config, user("admin").getId());
        Long hr = user("hr").getId();
        long before = approvalService.pendingCount(hr);
        Long id = applicationService.submit(user("zhangwei").getId(), baseForm(ApplicationType.SEAL, "人事复核"));
        var steps = taskRepository.findByApplicationIdOrderByStepOrderAsc(id);
        approvalService.decide(steps.get(0).getId(), hr, "approve", "");
        assertEquals(before, approvalService.pendingCount(hr));
        assertFalse(approvalService.pending(hr, 0).getContent().contains(steps.get(1)));
        assertNull(applicationService.detail(id, hr).getActionableTaskId());
        assertThrows(BusinessException.class, () -> approvalService.decide(steps.get(1).getId(), hr, "approve", ""));
    }

    @Test
    @Transactional
    void noUnrelatedManagerFallback() {
        Employee applicant = user("zhangwei");
        applicant.getDepartment().setManager(null);
        applicant.getDepartment().setDelegate(null);
        assertThrows(BusinessException.class, () -> applicationService.submit(applicant.getId(), expense(UUID.randomUUID())));
    }

    @Test
    void simultaneousDecisionsAdvanceOneStepAndNotifyOnce() throws Exception {
        Long id = applicationService.submit(user("zhangwei").getId(), expense(UUID.randomUUID()));
        Long task = taskRepository.findByApplicationIdOrderByStepOrderAsc(id).get(0).getId();
        Long manager = user("manager").getId();
        Long finance = user("finance").getId();
        long before = notificationService.unreadCount(finance);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<Boolean> approve = () -> {
                start.await();
                try {
                    return approvalService.decide(task, manager, "approve", "并发审批").isApproved();
                } catch (BusinessException handled) {
                    assertTrue(handled.getMessage().contains("已处理"));
                    return false;
                }
            };
            var a = pool.submit(approve);
            var b = pool.submit(approve);
            start.countDown();
            assertTrue(a.get() ^ b.get());
        }
        assertEquals(before + 1, notificationService.unreadCount(finance));
        assertEquals(2, applicationRepository.findById(id).orElseThrow().getCurrentStep());
    }

    @Test
    @Transactional
    void joiningRolePoolNotifiesNewCandidateOnceWithoutNotifyingOthersAgain() {
        Long id = applicationService.submit(user("zhangwei").getId(), expense(UUID.randomUUID()));
        Long first = taskRepository.findByApplicationIdOrderByStepOrderAsc(id).get(0).getId();
        approvalService.decide(first, user("manager").getId(), "approve", "");
        Long admin = user("admin").getId();
        Employee joining = user("lina");
        var form = new EmployeeEdit.Assignment(joining.getPosition(), joining.getDepartment().getId(),
                Role.FINANCE, joining.getRevision());
        employeeService.updateAssignment(joining.getId(), form, admin);
        employeeRepository.flush();
        employeeService.updateAssignment(joining.getId(), EmployeeEdit.Assignment.of(joining), admin);
        employeeService.toggleEnabled(user("finance").getId(), admin);
        assertEquals(1, notificationService.page(joining.getId(), true, 0).stream()
                .filter(n -> ("/applications/" + id).equals(n.getLink())).count());
        assertEquals(1, notificationService.page(user("finance2").getId(), true, 0).stream()
                .filter(n -> ("/applications/" + id).equals(n.getLink())).count());
        assertNotNull(applicationService.detail(id, joining.getId()).getActionableTaskId());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ApplicationType.class)
    @Transactional
    void defaultRouteReachesOnlyOneFinalDecision(ApplicationType type) {
        var approvers = switch (type) {
            case LEAVE, TRIP -> List.of("manager", "hr");
            case PROCUREMENT -> List.of("manager", "finance", "admin");
            case EXPENSE -> List.of("manager", "finance");
            case SEAL -> List.of("manager", "admin");
            case ROOM -> List.of("hr");
        };
        Long id = submitDefault(user("zhangwei").getId(), type);
        var chain = taskRepository.findByApplicationIdOrderByStepOrderAsc(id);
        assertEquals(approvers.size(), chain.size());
        for (int step = 0; step < chain.size(); step++) {
            assertEquals(1, chain.stream().filter(t -> t.getStatus() == TaskStatus.PENDING).count());
            var task = chain.get(step);
            assertEquals(TaskStatus.PENDING, task.getStatus());
            var actor = user(approvers.get(step));
            assertEquals(actor.getRole(), task.getApproverRole());
            var result = approvalService.decide(task.getId(), actor.getId(), "approve", "同意");
            assertEquals(step + 1 == chain.size(), result.isFinished());
        }
        assertEquals(ApplicationStatus.APPROVED, applicationRepository.findById(id).orElseThrow().getStatus());
        assertTrue(chain.stream().allMatch(t -> t.getStatus() == TaskStatus.APPROVED));
    }

    @Test
    @Transactional
    void meetingWithOneGuestMatchesTwoSeatTrial(@Autowired WorkflowService workflows) {
        var actor = user("zhangwei").getId();
        var form = workflows.toForm(ApplicationType.ROOM);
        form.setStepsText("人事行政复核|HR|ANY|BOTH\n大型会议复核|ADMIN|ANY|HIGH");
        form.setThreshold("2");
        var trial = workflows.trial(ApplicationType.ROOM, form, actor, "2");
        workflows.update(ApplicationType.ROOM, form, user("admin").getId());
        var id = submitDefault(actor, ApplicationType.ROOM);
        assertEquals(trial.explanation(), applicationRepository.findById(id).orElseThrow().getRouteNote());
        assertEquals(List.of(Role.HR, Role.ADMIN), taskRepository.findByApplicationIdOrderByStepOrderAsc(id)
                .stream().map(ApprovalTask::getApproverRole).toList());
    }

    private Long submitDefault(Long actor, ApplicationType type) {
        if (type == ApplicationType.ROOM) {
            var meeting = new EventForm();
            meeting.setSubmissionId(UUID.randomUUID());
            meeting.setMeeting(true);
            meeting.setTitle("项目复盘会");
            meeting.setRoomId(rooms.findByEnabledTrueOrderByName().getFirst().getId());
            meeting.setStartDate(LocalDate.now().plusDays(10));
            meeting.setEndDate(meeting.getStartDate());
            meeting.setStartTime("09:30");
            meeting.setEndTime("10:30");
            meeting.setGuestIds(List.of(user("manager").getId()));
            return meetings.save(actor, null, meeting).applicationId();
        }
        ApplicationForm form = baseForm(type, "默认流程检查");
        form.setSubmissionId(UUID.randomUUID());
        if (type.requiresAmount()) form.setAmount(new BigDecimal("128.40"));
        if (type.requiresPeriod()) {
            form.setStartDate(LocalDate.now());
            form.setEndDate(form.getStartDate());
        }
        return applicationService.submit(actor, form);
    }

    private Employee user(String username) {
        return employeeRepository.findByUsername(username).orElseThrow();
    }

    private ApplicationForm baseForm(ApplicationType type, String title) {
        ApplicationForm form = new ApplicationForm();
        form.setType(type);
        form.setTitle(title);
        form.setReason("用于自动化测试的申请事由，内容完整且不少于五个字符。");
        form.setPriority(Priority.NORMAL);
        return form;
    }
}
