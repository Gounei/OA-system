package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.HtmlUtils;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.DelegationService;

@SpringBootTest
@ActiveProfiles("test")
@WithUserDetails("manager")
@Transactional
class ApprovalNavigationTests {
    @Autowired private EmployeeRepository employees;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private ApplicationService applications;
    @Autowired private DelegationService delegations;
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private OaUserDetails actor(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    private Long submit() {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setType(ApplicationType.EXPENSE);
        form.setTitle("导航与预览验证");
        form.setReason("本月现场调研交通费用");
        form.setAmount(BigDecimal.TEN);
        return applications.submit(actor("zhangwei").getId(), form);
    }

    private String html(String path) throws Exception {
        return HtmlUtils.htmlUnescape(mvc.perform(get(URI.create(path))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void onlyWhitelistedFieldsReachTheSourcePage() throws Exception {
        Long id = submit();
        String detail = "/applications/" + id;
        assertThat(html(detail + "?source=history&page=2&keyword=unexpected&next=//example.org"))
                .contains("返回审批记录", "class=\"back-link\" href=\"/approvals/history?page=2\"")
                .doesNotContain("example.org", "name=\"keyword\" value=\"unexpected\"");
        assertThat(html(detail + "?source=ledger&seal=true&page=3"))
                .contains("返回办理台账", "href=\"/applications/ledger?page=3&seal=true\"");
        assertThat(html(detail + "?source=approvals&keyword=A%2BB%26C&page=1"))
                .contains("返回待办审批", "href=\"/approvals?page=1&keyword=A%2BB%26C&selected=" + id + "\"");
        assertThat(html(detail + "?source=dashboard&queueKind=approval"))
                .contains("返回工作台", "class=\"back-link\" href=\"/dashboard?queueKind=approval\"");
        assertThat(html("/dashboard?queueKind=approval"))
                .contains("data-queue=\"/approvals?selected=" + id + "&source=dashboard&queueKind=approval\"");
        assertThat(html(detail + "?source=https://example.org&returnUrl=//example.org"))
                .contains("返回申请列表").doesNotContain("example.org");
        assertThat(html(detail + "?source=payments")).doesNotContain("返回付款台账");
    }

    @Test
    void todosPreserveTheirOwnFiltersAndOpenAtTheSummary() throws Exception {
        Long id = submit();
        String context = "source=todos&kind=approval&q=%E9%AA%8C%E8%AF%81&sort=asc";
        String detail = "/applications/" + id + "?" + context;
        assertThat(html("/todos?kind=approval&q=%E9%AA%8C%E8%AF%81&sort=asc"))
                .contains("href=\"" + detail + "\"", "data-queue=\"/approvals?selected=" + id + "&" + context + "\"")
                .doesNotContain(detail + "#decision");
        assertThat(html("/approvals?selected=" + id + "&" + context))
                .contains("返回待办中心", "href=\"" + detail + "\"");
        assertThat(html(detail + "&todoPage=2&focus=urgent"))
                .contains("返回待办中心", "href=\"/todos?kind=approval&page=2&q=%E9%AA%8C%E8%AF%81&focus=urgent&sort=asc\"",
                        "href=\"#overview\"", "name=\"source\" value=\"todos\"");
        mvc.perform(get("/approvals").param("selected", id.toString()).param("page", "30")
                        .param("source", "todos").param("kind", "approval").param("todoPage", "2"))
                .andExpect(redirectedUrl("/applications/" + id + "?source=todos&kind=approval&todoPage=2"));
    }

    @Test
    void queueFiltersKeepTheWorkspaceContextAcrossSearchResetAndPagination() throws Exception {
        for (int i = 0; i < 7; i++) submit();
        String todos = "source=todos&kind=approval&q=A%2BB%26C&focus=urgent&sort=asc&todoPage=2";
        String queue = "/approvals?" + todos;
        String filtered = queue + "&keyword=%E9%AA%8C%E8%AF%81";
        assertThat(html(filtered + "&next=//example.org"))
                .contains("name=\"source\" value=\"todos\"", "name=\"q\" value=\"A+B&C\"",
                        "name=\"todoPage\" value=\"2\"", "href=\"" + queue + "\" class=\"panel-link\">清空",
                        "href=\"" + filtered + "&page=1\" aria-label=\"下一页\"")
                .doesNotContain("example.org");
        assertThat(html(filtered + "&page=1"))
                .contains("href=\"" + filtered + "\" aria-label=\"上一页\"", "返回待办中心")
                .doesNotContain("name=\"page\" value=\"1\"");
        String dashboard = "/approvals?source=dashboard&queueKind=approval";
        assertThat(html(dashboard + "&keyword=nonexistent&kind=ignored"))
                .contains("name=\"queueKind\" value=\"approval\"", "返回工作台",
                        "href=\"" + dashboard + "\" class=\"panel-link\">查看全部待办")
                .doesNotContain("ignored");
    }

    @Test
    void queueReturnsOnlyThisTasksPreviewAndAStableDecisionResult() throws Exception {
        Long id = submit();
        Long task = tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst().getId();
        String preview = "/applications/" + id + "/preview?taskId=" + task;
        assertThat(html("/approvals?selected=" + id)).contains("data-preview=\"" + preview + "\"");
        assertThat(html(preview)).contains("data-approval-preview", "data-task=\"" + task + "\"", "data-document",
                        "导航与预览验证", "data-decision-form", "name=\"_csrf\"", "name=\"applicationId\"")
                .doesNotContain("app-shell", "sidebar", "signerForm", "copyForm", "withdraw-box");
        String decide = "/approvals/tasks/" + task + "/decide?inline=true";
        mvc.perform(post(decide).with(csrf()).param("applicationId", id.toString()).param("decision", "approve"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.taskId").value(task))
                .andExpect(jsonPath("$.applicationId").value(id)).andExpect(jsonPath("$.next").value("advance"));
        mvc.perform(get(preview)).andExpect(status().isForbidden());
        mvc.perform(post(decide).with(csrf()).param("applicationId", id.toString()).param("decision", "approve"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.next").value("stay"));
        assertThat(html("/approvals/history")).contains("/applications/" + id + "?source=history&page=0");
        assertThat(html("/applications/" + id + "?source=approvals")).contains("href=\"/approvals\"")
                .doesNotContain("selected=" + id + "\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"zhangwei", "manager2", "hr", "finance", "admin"})
    void unrelatedActorsCannotPreviewOrDecideEvenWithApplicationReadAccess(String name) throws Exception {
        Long id = submit();
        Long task = tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst().getId();
        var account = user(actor(name));
        mvc.perform(get("/applications/" + id + "/preview?taskId=" + task).with(account))
                .andExpect(status().isForbidden());
        mvc.perform(post("/approvals/tasks/" + task + "/decide?inline=true").with(account).with(csrf())
                        .param("applicationId", id.toString()).param("decision", "approve"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.next").value("stay"));
        assertThat(tasks.findById(task).orElseThrow().getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void staleOrMixedTargetsDoNotWriteToEitherApplication() throws Exception {
        var id = submit();
        var other = submit();
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst();
        mvc.perform(get("/applications/" + other + "/preview?taskId=" + task.getId()))
                .andExpect(status().isForbidden());
        var url = "/approvals/tasks/" + task.getId() + "/decide";
        mvc.perform(post(url + "?inline=true").param("applicationId", id.toString()).param("decision", "approve"))
                .andExpect(status().isForbidden());
        mvc.perform(post(url + "?inline=true").with(csrf()).param("applicationId", other.toString()).param("decision", "approve"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.next").value("stay"));
        mvc.perform(post(url + "?inline=true").with(csrf()).param("applicationId", id.toString()).param("decision", "reject"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.next").value("stay"));
        assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(other).getFirst().getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void fullPageDecisionCarriesOnlyTheSourceContextBackToDetail() throws Exception {
        Long id = submit();
        Long task = tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst().getId();
        mvc.perform(post("/approvals/tasks/" + task + "/decide").with(csrf()).param("applicationId", id.toString())
                        .param("source", "todos").param("kind", "approval").param("todoPage", "2")
                        .param("q", "A+B&C").param("decision", "approve").param("comment", "已核实").param("next", "//evil"))
                .andExpect(redirectedUrl("/applications/" + id + "?source=todos&kind=approval&q=A%2BB%26C&todoPage=2"));
    }

    @Test
    @WithUserDetails("hr")
    void historyRefreshDoesNotReturnOrReinitializeTheNewDelegationForm() throws Exception {
        var d = employees.findByUsername("zhangwei").orElseThrow().getDepartment();
        var key = d.getId() + "/" + d.getManager().getId() + "/" + d.getDelegate().getId();
        var now = LocalDateTime.now();
        var id = delegations.create(actor("hr").getId(), key, now, now.plusDays(1), "外出培训");
        assertThat(html("/delegations?partial=history")).contains("外出培训", "data-delegation-history")
                .doesNotContain("delegation-form", "id=\"pair\"", "app-shell");
        var result = mvc.perform(post("/delegations/" + id + "/revoke?partial=history").with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(result).contains("已撤销", "data-revoked").doesNotContain("delegation-form", "id=\"pair\"");
        mvc.perform(get("/delegations?partial=history").with(user(actor("manager")))).andExpect(status().isForbidden());
    }
}
