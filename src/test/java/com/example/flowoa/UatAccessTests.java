package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.Page;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.dto.DepartmentForm;
import com.example.flowoa.dto.EmployeeEdit;
import com.example.flowoa.dto.EmployeeForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.DepartmentService;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.NotificationService;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:h2:mem:uat-access;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
})
@ActiveProfiles("test")
@Transactional
class UatAccessTests {
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeService people;
    @Autowired DepartmentService departments;
    @Autowired DepartmentRepository units;
    @Autowired NotificationService notices;
    @Autowired ApprovalService approvals;
    @Autowired ApplicationService applications;
    @Autowired ApprovalApplicationRepository records;
    @Autowired ApprovalTaskRepository tasks;
    @Autowired EntityManager em;
    @LocalServerPort int port;
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private Employee person(String name) {
        return employees.findByUsername(name).orElseThrow();
    }

    private Long submit(Long owner) {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setType(ApplicationType.SEAL);
        form.setTitle("验收合同用印");
        form.setReason("项目验收文件盖章");
        return applications.submit(owner, form);
    }

    private List<List<?>> snapshot(Long owner) {
        var page = notices.page(owner, false, 0);
        assertThat(page.hasNext()).isFalse();
        return page.stream().<List<?>>map(n -> List.of(n.getId(), n.getTitle(), n.isRead())).toList();
    }

    @Test
    void clearReadPreservesOtherRecipientsAndPendingTasks() {
        var a = person("manager").getId();
        var b = person("manager2").getId();
        notices.markAllRead(a);
        notices.clearRead(a);
        for (int i = 0; i < 3; i++) {
            notices.notifyEmployee(person("manager"), "提醒" + i, "日程提醒", NotificationType.SYSTEM, "/calendar");
        }
        notices.notifyEmployee(person("manager2"), "个人已读", "日程提醒", NotificationType.SYSTEM, "/calendar");
        notices.markAllRead(b);
        notices.notifyEmployee(person("manager2"), "个人提醒", "日程提醒", NotificationType.SYSTEM, "/calendar");
        var other = snapshot(b);
        var count = notices.unreadCount(b);
        var pending = approvals.pending(a, 0).map(ApprovalTask::getId).getContent();
        assertThat(pending).isNotEmpty();
        var protectedCards = notices.page(a, true, NotificationType.TODO, "", 0);
        assertThat(protectedCards).extracting(Notification::getApprovalTaskId).containsExactlyInAnyOrderElementsOf(pending);
        var ids = notices.page(a, true, 0).map(Notification::getId).getContent();
        assertThat(ids).hasSize(3);
        notices.open(ids.get(0), a);
        assertThat(notices.unreadCount(a)).isEqualTo(2);
        notices.open(ids.get(1), a);
        assertThat(notices.clearRead(a)).isEqualTo(2);
        assertThat(notices.page(a, true, 0)).extracting(Notification::getId).containsExactly(ids.get(2));
        notices.markAllRead(a);
        assertThat(notices.unreadCount(a)).isZero();
        var expected = new java.util.ArrayList<>(protectedCards.map(Notification::getId).getContent());
        expected.add(ids.get(2));
        assertThat(notices.page(a, false, 0)).extracting(Notification::getId).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(approvals.pending(a, 0).map(ApprovalTask::getId).getContent()).isEqualTo(pending);
        assertThat(snapshot(b)).isEqualTo(other);
        assertThat(notices.unreadCount(b)).isEqualTo(count);
    }

    @Test
    void fiveRolesSeeScopedTotalsAndPersonalQueues() throws Exception {
        var finance = person("finance").getId();
        var own = submit(finance);
        var other = submit(person("zhangwei").getId());
        var expense = approvals.pending(finance, 0).stream()
                .filter(task -> task.getApplication().getType() == ApplicationType.EXPENSE).findFirst().orElseThrow();
        approvals.decide(expense.getId(), finance, "approve", "审核通过");
        var rows = records.findAll();
        var month = YearMonth.now();
        for (String name : List.of("zhangwei", "manager", "finance", "hr", "admin")) {
            var actor = new OaUserDetails(person(name));
            boolean company = List.of("hr", "admin", "finance").contains(name);
            var model = mvc.perform(get("/dashboard").with(user(actor))).andExpect(status().isOk())
                    .andExpect(model().attribute("globalView", company)).andReturn().getModelAndView().getModel();
            var visible = rows.stream().filter(r -> company || r.getApplicant().getId().equals(actor.getId())).toList();
            var stats = (DashboardStats) model.get("stats");
            assertThat(stats.getTotalApplications()).as(name).isEqualTo(visible.size());
            var amount = visible.stream().filter(row -> row.getStatus() == ApplicationStatus.APPROVED)
                    .filter(row -> month.equals(YearMonth.from(row.getCompletedAt())))
                    .filter(row -> row.getType() == ApplicationType.EXPENSE || row.getType() == ApplicationType.PROCUREMENT)
                    .map(ApprovalApplication::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (company) assertThat(amount).isPositive();
            assertThat(stats.getMonthlyApprovedAmount()).as(name).isEqualByComparingTo(amount);
            mvc.perform(get("/api/notifications/unread-count").with(user(actor)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.actor").value(actor.getId().intValue()))
                    .andExpect(jsonPath("$.pending").value((int) approvals.pending(actor.getId(), 0).getTotalElements()))
                    .andExpect(jsonPath("$.unread").value((int) notices.page(actor.getId(), true, 0).getTotalElements()));
        }
        assertThat(applications.search(finance, "all", null, null, "验收合同用印", null, null, 0))
                .extracting(ApprovalApplication::getId).containsExactly(own);
        var principal = new OaUserDetails(person("finance"));
        var list = (Page<?>) mvc.perform(get("/applications").with(user(principal))
                        .param("scope", "all").param("keyword", "验收合同用印"))
                .andExpect(status().isOk()).andExpect(model().attribute("canViewAll", false))
                .andReturn().getModelAndView().getModel().get("applications");
        assertThat(list.getContent()).hasSize(1);
        assertThat(((ApprovalApplication) list.getContent().getFirst()).getId())
                .isEqualTo(own);
        mvc.perform(get("/applications/{id}", other).with(user(principal))).andExpect(redirectedUrl("/dashboard"))
                .andExpect(flash().attribute("error", "您没有查看该申请的权限"));
    }

    private MockHttpSession login(String name, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/login").with(csrf()).param("username", name).param("password", password))
                .andExpect(redirectedUrl("/dashboard")).andReturn().getRequest().getSession(false);
    }

    @Test
    void invalidChangesKeepOriginalPasswordUntilSuccessfulReplacement() throws Exception {
        String next = "newPassword567";
        var session = login("zhangwei", "123456");
        for (var input : List.of(List.of("wrong", next, next, "原密码不正确"),
                List.of("123456", "123456", "123456", "新密码不能与原密码相同"),
                List.of("123456", next, next + "x", "两次输入的新密码不一致"))) {
            mvc.perform(post("/profile/password").session(session).with(csrf())
                    .param("currentPassword", input.get(0)).param("newPassword", input.get(1))
                    .param("confirmPassword", input.get(2))).andExpect(status().isOk())
                    .andExpect(model().attribute("passwordError", input.get(3)));
            session = login("zhangwei", "123456");
        }
        mvc.perform(post("/profile/password").session(session).with(csrf()).param("currentPassword", "123456")
                .param("newPassword", next).param("confirmPassword", next)).andExpect(redirectedUrl("/login?changed"));
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(post("/login").with(csrf()).param("username", "zhangwei").param("password", "123456"))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(get("/dashboard").session(login("zhangwei", next))).andExpect(status().isOk());
    }

    private void assign(Employee employee, Long department, Role role, Long actor) {
        people.updateAssignment(employee.getId(), new EmployeeEdit.Assignment(employee.getPosition(),
                department, role, employee.getRevision()), actor);
        em.flush();
    }

    @Test
    void hrCannotManageAdministratorsAndAdminCannotDemoteSelf() {
        var admin = person("admin");
        var hr = person("hr").getId();
        var worker = person("zhangwei");
        var unit = worker.getDepartment().getId();
        var form = new EmployeeForm();
        form.setRole(Role.ADMIN);
        form.setDepartmentId(unit);
        form.setUsername("uatadmin");
        form.setFullName("测试管理员");
        form.setPosition("系统管理");
        form.setEmail("uatadmin@example.test");
        form.setPassword("newPassword567");
        form.setConfirmPassword("newPassword567");
        assertThatThrownBy(() -> people.create(form, hr)).isInstanceOf(BusinessException.class).hasMessageContaining("管理员");
        assertThatThrownBy(() -> assign(worker, unit, Role.ADMIN, hr)).hasMessageContaining("管理员");
        assertThatThrownBy(() -> people.toggleEnabled(admin.getId(), hr)).hasMessageContaining("管理员");
        assertThatThrownBy(() -> people.toggleEnabled(admin.getId(), admin.getId())).hasMessageContaining("不能停用当前登录账号");
        assertThatThrownBy(() -> assign(admin, admin.getDepartment().getId(), Role.EMPLOYEE, admin.getId()))
                .hasMessageContaining("不能修改自己的角色");
        em.flush();
        em.clear();
        assertThat(employees.findByUsername("uatadmin")).isEmpty();
        assertThat(person("zhangwei").getRole()).isEqualTo(Role.EMPLOYEE);
        assertThat(person("admin").isEnabled()).isTrue();
        assertThat(person("admin").getRole()).isEqualTo(Role.ADMIN);
        assertThat(employees.countByRoleAndEnabledTrue(Role.ADMIN)).isPositive();
    }

    @Test
    void departmentDeletionWaitsForEmployeeAndPendingManagerNode() {
        var admin = person("admin").getId();
        var form = new DepartmentForm();
        form.setCode("UAT25");
        form.setName("验收业务部");
        form.setManagerId(person("manager").getId());
        form.setDelegateId(form.getManagerId());
        assertThatThrownBy(() -> departments.create(form, admin)).isInstanceOf(BusinessException.class).hasMessageContaining("同一人");
        form.setDelegateId(person("manager2").getId());
        var unit = departments.create(form, admin);
        var worker = person("zhangwei");
        var original = worker.getDepartment().getId();
        assign(worker, unit, Role.EMPLOYEE, admin);
        var revision = departments.getById(unit).getRevision();
        assertThatThrownBy(() -> departments.delete(unit, admin, revision)).hasMessageContaining("仍有员工");
        var request = submit(worker.getId());
        assign(person("zhangwei"), original, Role.EMPLOYEE, admin);
        assertThatThrownBy(() -> departments.delete(unit, admin, revision)).hasMessageContaining("待处理的经理审批节点");
        applications.withdraw(request, worker.getId());
        departments.delete(unit, admin, revision);
        assertThat(units.existsById(unit)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"disable", "role"})
    void changedAccountInvalidatesEveryPendingRequest(String change) throws Exception {
        var finance = person("finance");
        var admin = person("admin").getId();
        var task = approvals.pending(finance.getId(), 0).getContent().getFirst();
        var requests = List.of(get("/todos"), get("/api/notifications/unread-count"),
                post("/approvals/tasks/{id}/decide", task.getId()).with(csrf()).param("decision", "approve"));
        var sessions = List.of(login("finance", "finance123"), login("finance", "finance123"), login("finance", "finance123"));
        if (change.equals("disable")) people.toggleEnabled(finance.getId(), admin);
        else assign(finance, finance.getDepartment().getId(), Role.EMPLOYEE, admin);
        for (int i = 0; i < requests.size(); i++) {
            mvc.perform(requests.get(i).session(sessions.get(i))).andExpect(redirectedUrl("/login?expired"))
                    .andExpect(content().string(""));
            assertThat(sessions.get(i).isInvalid()).isTrue();
        }
        em.flush();
        em.clear();
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    // 只缩短本测试上下文的空闲时间。容器实际维护会话生命周期。
    @TestConfiguration
    static class ShortSessions {
        @Bean
        HttpSessionListener shortTimeout() {
            return new HttpSessionListener() {
                @Override public void sessionCreated(HttpSessionEvent event) {
                    event.getSession().setMaxInactiveInterval(3);
                }
            };
        }
    }

    private HttpResponse<String> request(HttpClient client, String path, String form) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(15));
        if (form != null) request.header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String csrfField(HttpResponse<String> page) {
        assertThat(page.statusCode()).isEqualTo(200);
        var token = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(page.body());
        assertThat(token.find()).isTrue();
        return "_csrf=" + URLEncoder.encode(token.group(1), StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @ValueSource(strings = {"logout", "timeout"})
    void endedBrowserSessionCannotViewQueueOrDecide(String reason) throws Exception {
        var task = approvals.pending(person("finance").getId(), 0).getContent().getFirst();
        var jar = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        try (var client = HttpClient.newBuilder().cookieHandler(jar).build()) {
            String login = csrfField(request(client, "/login", null));
            var result = request(client, "/login", login + "&username=finance&password=finance123");
            assertThat(result.headers().firstValue("Location").orElseThrow()).endsWith("/dashboard");
            String form = csrfField(request(client, "/todos", null));
            var counts = request(client, "/api/notifications/unread-count", null);
            assertThat(counts.statusCode()).isEqualTo(200);
            assertThat(counts.body()).contains("\"pending\"");
            if (reason.equals("logout")) {
                var logout = request(client, "/logout", form);
                assertThat(logout.headers().firstValue("Location").orElseThrow()).endsWith("/login?logout");
            } else {
                Thread.sleep(3300);
            }
            var decision = request(client, "/approvals/tasks/" + task.getId() + "/decide", form + "&decision=approve");
            assertThat(decision.statusCode()).isEqualTo(403);
            for (var path : List.of("/todos", "/api/notifications/unread-count")) {
                var response = request(client, path, null);
                assertThat(response.statusCode()).isEqualTo(302);
                assertThat(response.headers().firstValue("Location").orElseThrow()).endsWith("/login");
                assertThat(response.body()).isEmpty();
            }
        }
        em.clear();
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.PENDING);
    }
}
