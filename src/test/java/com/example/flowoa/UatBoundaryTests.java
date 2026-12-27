package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EmployeeForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.DashboardService;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.NotificationService;
import com.example.flowoa.service.WorkflowService;
import com.example.flowoa.web.TemplateFormat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UatBoundaryTests {
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeService people;
    @Autowired ApplicationService applications;
    @Autowired ApprovalApplicationRepository records;
    @Autowired ApprovalTaskRepository tasks;
    @Autowired ApprovalService approvals;
    @Autowired NotificationService notices;
    @Autowired DashboardService dashboard;
    @Autowired WorkflowService workflows;

    private Employee user(String name) {
        return employees.findByUsername(name).orElseThrow();
    }

    private ApplicationForm request(ApplicationType type) {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("客户项目申请");
        form.setReason("客户项目现场验收");
        form.setType(type);
        if (type.requiresAmount()) form.setAmount(new BigDecimal("3480.00"));
        return form;
    }

    private Long submit(ApplicationForm form) {
        return applications.submit(user("zhangwei").getId(), form);
    }

    private ApprovalTask pending(Long id) {
        return tasks.findByApplicationIdOrderByStepOrderAsc(id).stream()
                .filter(task -> task.getStatus() == TaskStatus.PENDING).findFirst().orElseThrow();
    }

    private void approve(Long id, String actor) {
        approvals.decide(pending(id).getId(), user(actor).getId(), "approve", "");
    }

    @Test
    @WithUserDetails("zhangwei")
    void tc04SubmittedPeriodsCountBothEndsAndInvalidDatesCreateNothing(
            @Autowired WebApplicationContext context, @Autowired TemplateFormat fmt) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (var type : List.of(ApplicationType.LEAVE, ApplicationType.TRIP)) {
            var start = LocalDate.of(2028, 2, 28);
            int limit = type == ApplicationType.LEAVE ? 365 : 180;
            for (int days : new int[]{1, 3, limit}) {
                var form = request(type);
                form.setStartDate(start);
                form.setEndDate(start.plusDays(days - 1L));
                var record = records.findById(submit(form)).orElseThrow();
                assertThat(fmt.days(record.getStartDate(), record.getEndDate())).isEqualTo(days);
                if (days == 3) assertThat(record.getEndDate()).isEqualTo(LocalDate.of(2028, 3, 1));
            }
            long accepted = records.count();
            var invalid = request(type);
            invalid.setStartDate(start);
            invalid.setEndDate(start.plusDays(limit));
            assertThatThrownBy(() -> submit(invalid)).isInstanceOf(BusinessException.class)
                    .hasMessageContaining(limit + " 天");
            invalid.setEndDate(start.minusDays(1));
            assertThatThrownBy(() -> submit(invalid)).hasMessageContaining("不能早于开始日期");
            String path = type == ApplicationType.LEAVE ? "leave" : "trip";
            mvc.perform(post("/applications/new/" + path).with(csrf()).param("type", type.name())
                            .param("submissionId", UUID.randomUUID().toString())
                            .param("title", "日期校验").param("reason", "日期边界验证")
                            .param("startDate", "2027-02-29").param("endDate", "2027-03-01"))
                    .andExpect(model().attributeHasFieldErrors("form", "startDate"));
            assertThat(records.count()).isEqualTo(accepted);
        }
    }

    @Test
    void tc02ManagerTripUsesOnlyTheDesignatedDelegate() {
        var owner = user("manager");
        var delegate = user("manager2");
        long before = approvals.pendingCount(delegate.getId());
        var trip = request(ApplicationType.TRIP);
        trip.setStartDate(LocalDate.now());
        trip.setEndDate(LocalDate.now());
        var id = applications.submit(owner.getId(), trip);
        assertThat(pending(id).getApprover().getId()).isEqualTo(delegate.getId());
        assertThat(approvals.pendingCount(delegate.getId())).isEqualTo(before + 1);
        long total = records.count();
        owner.getDepartment().setDelegate(null);
        trip.setSubmissionId(UUID.randomUUID());
        assertThatThrownBy(() -> applications.submit(owner.getId(), trip)).hasMessageContaining("独立审批人");
        assertThat(records.count()).isEqualTo(total);
        assertThat(approvals.pendingCount(delegate.getId())).isEqualTo(before + 1);
    }

    @Test
    @WithUserDetails("zhangwei")
    void tc07And16PublicationCannotChangeInFlightProcurement(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var type = ApplicationType.PROCUREMENT;
        var admin = user("admin").getId();
        var id = submit(request(type));
        approve(id, "manager");
        var config = workflows.toForm(type);
        var opened = request(type);
        opened.setFlowRevision(config.getRevision());
        long total = records.count();
        mvc.perform(post("/applications/new/leave").with(csrf()).param("type", "PROCUREMENT")
                        .param("title", "会议设备采购").param("reason", "采购一批会议设备").param("amount", "3480"))
                .andExpect(flash().attributeExists("error"));
        config.setStepsText("预算|FINANCE\n部门|MANAGER\n终审|ADMIN");
        config.setEnabled(false);
        workflows.update(type, config, admin);
        assertThatThrownBy(() -> submit(opened)).hasMessageContaining("流程已更新");
        assertThatThrownBy(() -> submit(request(type))).hasMessageContaining("流程已停用");
        assertThat(records.count()).isEqualTo(total);
        approve(id, "finance");
        approve(id, "admin");
        assertThat(records.findById(id).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        var reopen = workflows.toForm(type);
        reopen.setEnabled(true);
        workflows.update(type, reopen, admin);
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(submit(request(type))))
                .extracting(ApprovalTask::getStepName).containsExactly("预算", "部门", "终审");
    }

    @Test
    void tc14And22OnlyTheCurrentAssigneeOrActivePoolCanAct() {
        var id = submit(request(ApplicationType.EXPENSE));
        var delegate = user("manager2").getId();
        var first = pending(id).getId();
        assertThatThrownBy(() -> applications.detail(id, delegate)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> approvals.decide(first, delegate, "approve", "")).hasMessageContaining("待办范围");
        approve(id, "manager");
        var current = pending(id).getId();
        var alternate = user("finance2").getId();
        var reminder = notices.page(alternate, true, 0).stream()
                .filter(n -> current.equals(n.getApprovalTaskId())).findFirst().orElseThrow();
        approve(id, "finance");
        assertThat(notices.open(reminder.getId(), alternate)).isEqualTo("/notifications");
        assertThat(reminder.isRead()).isTrue();
        assertThat(reminder.getLink()).isNull();
        assertThatThrownBy(() -> applications.detail(id, alternate)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> approvals.decide(current, alternate, "approve", "")).hasMessageContaining("已处理");
    }

    @Test
    void tc32AdminRequesterRequiresAnIndependentFinalApprover() {
        var admin = user("admin").getId();
        var other = user("admin2");
        other.setEnabled(false);
        var order = request(ApplicationType.PROCUREMENT);
        assertThatThrownBy(() -> applications.submit(admin, order)).hasMessageContaining("独立审批人");
        other.setEnabled(true);
        var id = applications.submit(admin, order);
        approve(id, "manager");
        approve(id, "finance");
        assertThatThrownBy(() -> approve(id, "admin")).hasMessageContaining("不能审批本人");
        approve(id, "admin2");
        assertThat(records.findById(id).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
    }

    @Test
    void tc05And06OnlyExactAmountsAndIdenticalRetriesAreAccepted() {
        var form = request(ApplicationType.EXPENSE);
        long before = records.count();
        for (String input : List.of("0", "-1", "0.001", "10000000000")) {
            form.setAmount(new BigDecimal(input));
            assertThatThrownBy(() -> submit(form)).isInstanceOf(BusinessException.class);
            assertThat(records.count()).isEqualTo(before);
        }
        form.setAmount(new BigDecimal("0.01"));
        Long id = submit(form);
        assertThat(submit(form)).isEqualTo(id);
        form.setAmount(new BigDecimal("9999999999.99"));
        assertThatThrownBy(() -> submit(form)).hasMessageContaining("表单已提交");
        assertThat(records.findById(id).orElseThrow().getAmount()).isEqualByComparingTo("0.01");
        form.setSubmissionId(UUID.randomUUID());
        assertThat(records.findById(submit(form)).orElseThrow().getAmount()).isEqualByComparingTo("9999999999.99");
        assertThat(records.count()).isEqualTo(before + 2);
    }

    private void completed(ApplicationType type, String amount, ApplicationStatus status,
                           LocalDateTime created, LocalDateTime finished) {
        var item = new ApprovalApplication();
        item.setApplicant(user("zhangwei"));
        item.setTitle(type.getLabel());
        item.setReason("月度核算样本");
        item.setPriority(Priority.NORMAL);
        item.setType(type);
        if (amount != null) item.setAmount(new BigDecimal(amount));
        item.setStatus(status);
        item.setCreatedAt(created);
        item.setCompletedAt(finished);
        records.save(item);
    }

    @Test
    void tc18FourRecordsAreCountedByCreationAndCompletionMonth() {
        // 选无预置数据的年份，第一笔恰在北京时间 4 月 1 日零点办结。
        var march = YearMonth.of(YearMonth.now().getYear() + 5, 3);
        var start = march.plusMonths(1).atDay(1).atStartOfDay();
        completed(ApplicationType.EXPENSE, "800", ApplicationStatus.APPROVED, start.minusSeconds(1), start);
        completed(ApplicationType.PROCUREMENT, "2000", ApplicationStatus.APPROVED, start, start.plusDays(1));
        completed(ApplicationType.LEAVE, null, ApplicationStatus.APPROVED, start.plusDays(1), start.plusDays(2));
        completed(ApplicationType.EXPENSE, "500", ApplicationStatus.REJECTED, start.plusDays(2), start.plusDays(3));
        for (String name : List.of("finance", "zhangwei")) {
            var who = new OaUserDetails(user(name));
            var previous = dashboard.stats(who, march);
            assertThat(previous.getMonthlyNew()).isOne();
            assertThat(previous.getMonthlyApproved()).isZero();
            assertThat(previous.getMonthlyApprovedAmount()).isZero();
            var april = dashboard.stats(who, march.plusMonths(1));
            assertThat(april.getMonthlyNew()).isEqualTo(3);
            assertThat(april.getMonthlyApproved()).isEqualTo(3);
            assertThat(april.getMonthlyApprovedAmount()).isEqualByComparingTo("2800.00");
        }
    }

    private Long create(String username, String email) {
        var form = new EmployeeForm();
        form.setUsername(username);
        form.setEmail(email);
        form.setFullName("同名验收员工");
        form.setDepartmentId(user("zhangwei").getDepartment().getId());
        form.setPosition("工程师");
        form.setPassword("testOnly42");
        form.setConfirmPassword(form.getPassword());
        return people.create(form, user("hr").getId());
    }

    @Test
    void tc24And33SameNamesRemainIsolatedAcrossPagesDetailsAndMessages() {
        var a = create("uat_a", "a@example.test");
        assertThatThrownBy(() -> create("uat_a", "b@example.test")).hasMessageContaining("账号已存在");
        assertThatThrownBy(() -> create("uat_b", "A@EXAMPLE.TEST")).hasMessageContaining("邮箱");
        var b = create("uat_b", "b@example.test");
        var first = employees.findById(a).orElseThrow();
        var second = employees.findById(b).orElseThrow();
        assertThat(second.getEmployeeNo()).isNotBlank();
        assertThat(first.getEmployeeNo()).isNotBlank().isNotEqualTo(second.getEmployeeNo());
        var expense = ApplicationType.EXPENSE;
        var open = ApplicationStatus.PENDING;
        for (int i = 0; i < 9; i++) applications.submit(a, request(expense));
        var other = applications.submit(b, request(expense));
        String no = records.findById(other).orElseThrow().getApplicationNo();
        for (int page = 0; page <= 1; page++) {
            var own = applications.search(a, "all", open, expense, first.getFullName(), null, null, page);
            assertThat(own.getTotalElements()).isEqualTo(9);
            assertThat(own.getContent()).isNotEmpty().allMatch(row -> row.getApplicantNo().equals(first.getEmployeeNo()));
        }
        var hr = user("hr").getId();
        var company = applications.search(hr, "all", open, expense, first.getFullName(), null, null, 0);
        assertThat(company.getTotalElements()).isEqualTo(10);
        assertThat(company.getContent()).extracting(ApprovalApplication::getApplicantNo)
                .contains(first.getEmployeeNo(), second.getEmployeeNo());
        assertThat(applications.search(a, "all", open, expense, no, null, null, 0)).isEmpty();
        assertThat(applications.search(b, "all", open, expense, no, null, null, 0).getContent())
                .extracting(ApprovalApplication::getId).containsExactly(other);
        assertThatThrownBy(() -> applications.detail(other, a)).isInstanceOf(BusinessException.class);
        approve(other, "manager");
        assertThat(notices.page(a, false, 0)).isEmpty();
        assertThat(notices.page(b, false, 0).getContent()).extracting(n -> n.getLink())
                .containsExactly("/applications/" + other);
    }

    @Test
    @WithUserDetails("zhangwei")
    void tc27FieldErrorsKeepOtherFieldsAndAcceptBothLimits(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        long before = records.count();
        for (var field : List.of("title", "reason")) {
            int min = field.equals("title") ? 2 : 5;
            int max = field.equals("title") ? 120 : 2000;
            for (int size : List.of(0, min - 1, min, max, max + 1)) {
                String value = size == 0 ? "     " : "文".repeat(size);
                var result = mvc.perform(post("/applications/new/expense").with(csrf())
                        .param("type", "EXPENSE").param("submissionId", UUID.randomUUID().toString())
                        .param("amount", "120.50").param("title", field.equals("title") ? value : "保留标题")
                        .param("reason", field.equals("reason") ? value : "保留申请事由"));
                if (size == min || size == max) {
                    result.andExpect(redirectedUrlPattern("/applications/*"));
                    before++;
                } else {
                    var html = result.andExpect(model().attributeHasFieldErrors("form", field))
                            .andReturn().getResponse().getContentAsString();
                    assertThat(html).contains("120.50", field.equals("title") ? "保留申请事由" : "保留标题");
                }
                assertThat(records.count()).isEqualTo(before);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROCUREMENT", "SEAL"})
    void tc28And29OnlyTerminalApprovalContributesToStatistics(String kind) {
        var type = ApplicationType.valueOf(kind);
        var who = new OaUserDetails(user("finance"));
        var month = YearMonth.now();
        var before = dashboard.stats(who, month);
        var form = request(type);
        if (type == ApplicationType.SEAL) {
            form.setAmount(new BigDecimal("3480.00"));
            form.setStartDate(LocalDate.now());
            form.setEndDate(LocalDate.now());
            form.getDetails().setCategory("合同章");
        }
        var id = submit(form);
        var record = records.findById(id).orElseThrow();
        if (type == ApplicationType.SEAL) {
            assertThat(record.getAmount()).isNull();
            assertThat(record.getStartDate()).isNull();
            assertThat(record.getEndDate()).isNull();
        }
        approve(id, "manager");
        if (type == ApplicationType.PROCUREMENT) approve(id, "finance");
        assertThat(record.getStatus()).isEqualTo(ApplicationStatus.PENDING);
        var middle = dashboard.stats(who, month);
        assertThat(middle.getMonthlyApproved()).isEqualTo(before.getMonthlyApproved());
        assertThat(middle.getMonthlyApprovedAmount()).isEqualByComparingTo(before.getMonthlyApprovedAmount());
        approve(id, "admin");
        assertThat(record.getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        var after = dashboard.stats(who, month);
        assertThat(after.getMonthlyApproved()).isEqualTo(before.getMonthlyApproved() + 1);
        var delta = type == ApplicationType.PROCUREMENT ? new BigDecimal("3480.00") : BigDecimal.ZERO;
        assertThat(after.getMonthlyApprovedAmount()).isEqualByComparingTo(before.getMonthlyApprovedAmount().add(delta));
    }

    private void configure(String steps) {
        var form = workflows.toForm(ApplicationType.EXPENSE);
        form.setStepsText(steps);
        workflows.update(ApplicationType.EXPENSE, form, user("admin").getId());
    }

    @Test
    void tc30InvalidEditsPreserveTheLastPublishedRoute() {
        configure("经理|MANAGER");
        assertThatThrownBy(() -> configure("")).hasMessageContaining("至少一个");
        assertThat(pending(submit(request(ApplicationType.EXPENSE))).getStepName()).isEqualTo("经理");
        String six = "经理|MANAGER\n复核|HR\n人事|HR\n预算|FINANCE\n财务|FINANCE\n终审|ADMIN";
        configure(six);
        long revision = workflows.getFlow(ApplicationType.EXPENSE).getRevision();
        assertThatThrownBy(() -> configure(six + "\n额外审批|ADMIN")).hasMessageContaining("最多配置 6 个");
        assertThatThrownBy(() -> configure("无效|EMPLOYEE")).hasMessageContaining("不能是普通员工");
        var id = submit(request(ApplicationType.EXPENSE));
        assertThat(records.findById(id).orElseThrow().getFlowRevision()).isEqualTo(revision);
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(id)).extracting(ApprovalTask::getStepName)
                .containsExactly("经理", "复核", "人事", "预算", "财务", "终审");
    }

    @Test
    void tc10And37RejectionRequiresOneToFiveHundredCharactersAndApprovalAllowsNone(@Autowired EntityManager em) {
        var id = submit(request(ApplicationType.PROCUREMENT));
        var manager = user("manager").getId();
        var task = pending(id);
        String limit = "核".repeat(500);
        for (String text : List.of("  ", limit + "字")) {
            assertThatThrownBy(() -> approvals.decide(task.getId(), manager, "reject", text))
                    .isInstanceOf(BusinessException.class);
            assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING);
        }
        approvals.decide(task.getId(), manager, "reject", limit);
        em.flush();
        em.clear();
        var detail = applications.detail(id, user("zhangwei").getId());
        assertThat(detail.getApplication().getStatus()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(detail.getTasks()).extracting(ApprovalTask::getStatus)
                .containsExactly(TaskStatus.REJECTED, TaskStatus.CANCELLED, TaskStatus.CANCELLED);
        assertThat(detail.getTasks().getFirst().getComment()).isEqualTo(limit);
        var another = submit(request(ApplicationType.PROCUREMENT));
        approve(another, "manager");
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(another).getFirst().getStatus())
                .isEqualTo(TaskStatus.APPROVED);
    }
}
