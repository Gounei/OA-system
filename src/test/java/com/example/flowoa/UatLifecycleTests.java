package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.AuditLog;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EmployeeEdit;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.DepartmentService;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.WorkflowService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:uat-lifecycle;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class UatLifecycleTests {
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeService people;
    @Autowired DepartmentService departments;
    @Autowired WorkflowService flows;
    @Autowired ApplicationService applications;
    @Autowired ApprovalService approvals;
    @Autowired ApprovalApplicationRepository records;
    @Autowired ApprovalTaskRepository tasks;
    @Autowired NotificationRepository notifications;
    @Autowired AuditLogRepository audit;

    private Employee user(String account) {
        return employees.findByUsername(account).orElseThrow();
    }

    private Long id(String account) {
        return user(account).getId();
    }

    private void assign(Employee employee, Long department, Role role) {
        people.updateAssignment(employee.getId(), new EmployeeEdit.Assignment(
                employee.getPosition(), department, role, employee.getRevision()), id("admin"));
    }

    private ApplicationForm form(ApplicationType type) {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle(type == ApplicationType.LEAVE ? "周五调休" : "交通费报销");
        form.setReason("项目现场验收结束");
        form.setType(type);
        if (type == ApplicationType.LEAVE) {
            form.setStartDate(LocalDate.now().plusWeeks(3));
            form.setEndDate(form.getStartDate());
        } else {
            form.setAmount(new BigDecimal("215.00"));
        }
        return form;
    }

    private List<ApprovalTask> chain(Long application) {
        return tasks.findByApplicationIdOrderByStepOrderAsc(application);
    }

    private void assertOnlyTodo(Long application, Long task, Long recipient) {
        assertThat(notifications.approvalReminders(application, null)).singleElement().satisfies(n -> {
            assertThat(n.getRecipient().getId()).isEqualTo(recipient);
            assertThat(n.getApprovalTaskId()).isEqualTo(task);
            assertThat(n.getLink()).isEqualTo("/applications/" + application);
            assertThat(n.isRead()).isFalse();
        });
        assertThat(applications.detail(application, recipient).getActionableTaskId()).isEqualTo(task);
    }

    @ParameterizedTest(name = "TC03 原负责人转任代理 = {0}")
    @ValueSource(booleans = {false, true})
    void tc03OriginalDepartmentHandsOffAfterApplicantTransfer(boolean keepAsDelegate) {
        var employee = user("zhangwei");
        var original = employee.getDepartment();
        var app = applications.submit(employee.getId(), form(ApplicationType.EXPENSE));
        var task = chain(app).getFirst().getId();
        var oldManager = id("manager");
        var newManager = id("manager2");
        assign(employee, user("wangfang").getDepartment().getId(), Role.EMPLOYEE);
        assertThat(employee.getDepartment().getId()).isNotEqualTo(original.getId());
        assertOnlyTodo(app, task, oldManager);
        var oldNoticeId = notifications.approvalReminders(app, task).getFirst().getId();

        var edit = departments.toForm(original);
        edit.setManagerId(newManager);
        edit.setDelegateId(keepAsDelegate ? oldManager : null);
        departments.update(original.getId(), edit, id("admin"));
        assertThat(records.findById(app).orElseThrow().getApplicantDepartmentId()).isEqualTo(original.getId());
        assertOnlyTodo(app, task, newManager);
        var oldNotice = notifications.findById(oldNoticeId).orElseThrow();
        assertThat(oldNotice.isRead()).isTrue();
        assertThat(oldNotice.getLink()).isNull();
        assertThatThrownBy(() -> approvals.decide(task, oldManager, "approve", "")).hasMessageContaining("待办范围");
        approvals.decide(task, newManager, "approve", "接手办理");
        assertThatThrownBy(() -> approvals.decide(task, oldManager, "approve", "")).hasMessageContaining("已处理");
        var updated = chain(app);
        assertThat(updated).extracting(ApprovalTask::getStatus).containsExactly(TaskStatus.APPROVED, TaskStatus.PENDING);
        assertThat(updated.getFirst().getApprover().getId()).isEqualTo(newManager);
        assertThat(updated.getFirst().getComment()).isEqualTo("接手办理");
    }

    private void swapManagers() {
        var department = user("zhangwei").getDepartment();
        var edit = departments.toForm(department);
        edit.setManagerId(id("manager2"));
        edit.setDelegateId(id("manager"));
        departments.update(department.getId(), edit, id("admin"));
    }

    @Test
    void tc03PausedManagerStepNotifiesTheNewLeadOnlyAfterTheExtraVote() {
        var app = applications.submit(id("zhangwei"), form(ApplicationType.EXPENSE));
        var original = chain(app).getFirst();
        var hr = id("hr");
        approvals.addSigner(original.getId(), id("manager"), hr, "BEFORE", "先核对差旅日期");
        var extra = chain(app).getFirst();
        assertOnlyTodo(app, extra.getId(), hr);

        swapManagers();
        assertThat(original.getStatus()).isEqualTo(TaskStatus.WAITING);
        assertOnlyTodo(app, extra.getId(), hr);
        approvals.decide(extra.getId(), hr, "approve", "核对完成");
        assertOnlyTodo(app, original.getId(), id("manager2"));
        assertThatThrownBy(() -> approvals.decide(original.getId(), id("manager"), "approve", ""))
                .hasMessageContaining("待办范围");
        approvals.decide(original.getId(), id("manager2"), "approve", "");
        assertThat(chain(app)).extracting(ApprovalTask::getStatus)
                .containsExactly(TaskStatus.APPROVED, TaskStatus.APPROVED, TaskStatus.PENDING);
    }

    @Test
    void tc03ManagerSwapKeepsNamedSignersAndJointVotes() {
        var approver = id("manager");
        var successor = id("manager2");
        var applicant = id("zhangwei");
        var expense = flows.toForm(ApplicationType.EXPENSE);
        expense.setStepsText("财务审核|FINANCE");
        flows.update(ApplicationType.EXPENSE, expense, id("admin"));
        var named = applications.submit(applicant, form(ApplicationType.EXPENSE));
        approvals.addSigner(chain(named).getFirst().getId(), id("finance"), approver, "BEFORE", "请原经理核对");
        var extra = chain(named).getFirst().getId();

        var leave = flows.toForm(ApplicationType.LEAVE);
        leave.setStepsText("经理会签|MANAGER|ALL|BOTH");
        flows.update(ApplicationType.LEAVE, leave, id("admin"));
        var joint = applications.submit(applicant, form(ApplicationType.LEAVE));
        var firstVote = applications.detail(joint, approver).getActionableTaskId();
        var secondVote = applications.detail(joint, successor).getActionableTaskId();
        assertThat(firstVote).isNotNull().isNotEqualTo(secondVote);

        swapManagers();
        assertOnlyTodo(named, extra, approver);
        assertThat(applications.detail(joint, approver).getActionableTaskId()).isEqualTo(firstVote);
        assertThat(applications.detail(joint, successor).getActionableTaskId()).isEqualTo(secondVote);
        assertThat(notifications.approvalReminders(joint, null)).hasSize(2);
        approvals.decide(extra, approver, "approve", "");
        assertThat(approvals.decide(firstVote, approver, "approve", "").isWaitingForOthers()).isTrue();
        assertThat(approvals.decide(secondVote, successor, "approve", "").isFinished()).isTrue();
    }

    @Test
    void tc08LeaveWithdrawalPreservesManagerOpinionAndAllowsASeparateRequest() {
        var applicant = id("zhangwei");
        var leave = form(ApplicationType.LEAVE);
        var old = applications.submit(applicant, leave);
        var steps = chain(old);
        approvals.decide(steps.getFirst().getId(), id("manager"), "approve", "已协调项目排期");
        var hr = id("hr");
        var review = applications.detail(old, hr).getActionableTaskId();
        assertThat(review).isEqualTo(steps.getLast().getId());
        applications.withdraw(old, applicant);
        assertThatThrownBy(() -> approvals.decide(review, hr, "approve", "")).hasMessageContaining("已处理");
        assertThat(steps).extracting(ApprovalTask::getStatus).containsExactly(TaskStatus.APPROVED, TaskStatus.CANCELLED);
        assertThat(steps.getFirst().getComment()).isEqualTo("已协调项目排期");
        assertThat(notifications.approvalReminders(old, null)).isEmpty();
        var previous = records.findById(old).orElseThrow();
        assertThat(previous.getStatus()).isEqualTo(ApplicationStatus.WITHDRAWN);
        leave.setSubmissionId(UUID.randomUUID());
        var next = applications.submit(applicant, leave);
        assertThat(next).isNotEqualTo(old);
        assertThat(records.findById(next).orElseThrow().getApplicationNo()).isNotEqualTo(previous.getApplicationNo());
        assertOnlyTodo(next, chain(next).getFirst().getId(), id("manager"));
    }

    @Test
    void tc11HrApplicantNeedsTwoOtherReviewersForConsecutiveHrSteps() {
        var flow = flows.toForm(ApplicationType.LEAVE);
        flow.setStepsText("人事初审|HR\n人事复核|HR");
        flows.update(ApplicationType.LEAVE, flow, id("admin"));
        var applicant = id("hr");
        var leave = form(ApplicationType.LEAVE);
        long before = records.count();
        assertThatThrownBy(() -> applications.submit(applicant, leave)).hasMessageContaining("独立审批人");
        assertThat(records.count()).isEqualTo(before);

        var extra = user("wangfang");
        assign(extra, user("hr").getDepartment().getId(), Role.HR);
        var app = applications.submit(applicant, leave);
        var first = chain(app).getFirst().getId();
        var second = chain(app).getLast().getId();
        assertThatThrownBy(() -> approvals.decide(first, applicant, "approve", "")).hasMessageContaining("不能审批本人");
        var reviewer = id("hr2");
        approvals.decide(first, reviewer, "approve", "");
        assertOnlyTodo(app, second, extra.getId());
        assertThatThrownBy(() -> approvals.decide(second, reviewer, "approve", "")).hasMessageContaining("待办范围");
        approvals.decide(second, extra.getId(), "approve", "复核完成");
        assertThat(records.findById(app).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
    }

    @Test
    @DirtiesContext
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void tc13MissingFinanceRollsBackTheManagerDecisionUntilRetry() {
        var app = applications.submit(id("zhangwei"), form(ApplicationType.EXPENSE));
        var manager = id("manager");
        var task = chain(app).getFirst().getId();
        // 模拟外部同步停用，跳过员工管理本身的覆盖检查。让业务事务独立提交或回滚。
        var finance = user("finance");
        var reserve = user("finance2");
        finance.setEnabled(false);
        reserve.setEnabled(false);
        employees.saveAllAndFlush(List.of(finance, reserve));
        assertThatThrownBy(() -> approvals.decide(task, manager, "approve", "第一次"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("财务审核");
        assertOnlyTodo(app, task, manager);
        var current = chain(app);
        assertThat(current).extracting(ApprovalTask::getStatus).containsExactly(TaskStatus.PENDING, TaskStatus.WAITING);
        assertThat(current.getFirst().getComment()).isNull();
        assertThat(audit.findAll()).filteredOn(log -> "申请".equals(log.getTargetType()) && app.equals(log.getTargetId()))
                .extracting(AuditLog::getAction).containsExactly("提交申请");
        people.toggleEnabled(finance.getId(), id("admin"));
        approvals.decide(task, manager, "approve", "再次确认");
        assertOnlyTodo(app, current.getLast().getId(), finance.getId());
        assertThat(chain(app).getFirst().getComment()).isEqualTo("再次确认");
    }

    @Test
    @DirtiesContext
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void tc26FinanceHandoverPreservesCoverageAndExpiresTheOldSession(
            @Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var session = (MockHttpSession) mvc.perform(post("/login").with(csrf())
                        .param("username", "finance").param("password", "finance123"))
                .andExpect(redirectedUrl("/dashboard")).andReturn().getRequest().getSession(false);
        var admin = id("admin");
        var finance = id("finance");
        var reserve = id("finance2");
        assertThat(people.toggleEnabled(reserve, admin)).isFalse();
        var app = applications.submit(id("zhangwei"), form(ApplicationType.EXPENSE));
        approvals.decide(chain(app).getFirst().getId(), id("manager"), "approve", "");
        var task = chain(app).getLast().getId();
        assertThatThrownBy(() -> people.toggleEnabled(finance, admin)).hasMessageContaining("财务");
        assertThat(user("finance").isEnabled()).isTrue();
        assertOnlyTodo(app, task, finance);
        mvc.perform(get("/approvals").session(session)).andExpect(status().isOk());

        assertThat(people.toggleEnabled(reserve, admin)).isTrue();
        assertThat(people.toggleEnabled(finance, admin)).isFalse();
        assertOnlyTodo(app, task, reserve);
        mvc.perform(get("/approvals").session(session)).andExpect(redirectedUrl("/login?expired"));
        assertThat(session.isInvalid()).isTrue();
        approvals.decide(task, reserve, "approve", "已接手");
        assertThat(records.findById(app).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
    }

    @Test
    void tc40HistoryKeepsSubmissionIdentityAndRouteButShowsLivePhone(@Autowired EntityManager em) {
        var employee = user("zhangwei");
        var applicant = employee.getId();
        var originalName = employee.getFullName();
        var originalDepartment = employee.getDepartment().getName();
        var before = applications.submit(applicant, form(ApplicationType.EXPENSE));
        var admin = id("admin");
        var profile = new EmployeeEdit.Profile("新姓名", employee.getEmail(), "13812345678", employee.getRevision());
        people.updateProfile(applicant, profile, admin);
        em.flush();
        var destination = user("lina").getDepartment();
        assign(employee, destination.getId(), Role.EMPLOYEE);
        var flow = flows.toForm(ApplicationType.EXPENSE);
        flow.setStepsText("调岗后业务确认|MANAGER\n财务终审|FINANCE");
        flows.update(ApplicationType.EXPENSE, flow, admin);
        var after = applications.submit(applicant, form(ApplicationType.EXPENSE));
        em.flush();
        em.clear();
        var old = applications.detail(before, applicant);
        var latest = applications.detail(after, applicant);
        assertThat(old.getApplication().getApplicantName()).isEqualTo(originalName);
        assertThat(old.getApplication().getApplicantDepartment()).isEqualTo(originalDepartment);
        assertThat(old.getApplication().getApplicant().getPhone()).isEqualTo(profile.phone());
        assertThat(old.getTasks()).extracting(ApprovalTask::getStepName).containsExactly("部门经理审批", "财务审核");
        assertThat(latest.getApplication().getApplicantName()).isEqualTo(profile.fullName());
        assertThat(latest.getApplication().getApplicantDepartment()).isEqualTo(destination.getName());
        assertThat(latest.getApplication().getApplicant().getPhone()).isEqualTo(profile.phone());
        assertThat(latest.getTasks()).extracting(ApprovalTask::getStepName).containsExactly("调岗后业务确认", "财务终审");
        assertThat(latest.getTasks().getFirst().getApprover().getId()).isEqualTo(id("manager2"));
    }
}
