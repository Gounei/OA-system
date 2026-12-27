package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.service.WorkflowService;

@SpringBootTest
@ActiveProfiles("test")
@WithUserDetails("zhangwei")
@Transactional
class ApplicationPageTests {
    private static final String CENTER = "/applications/new";
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void centerLinksToEveryApplication() throws Exception {
        String center = page(CENTER);
        assertThat(center).contains("申请中心").doesNotContain("data-application");
        for (ApplicationType type : ApplicationType.values()) {
            assertThat(center).contains("href=\"" + CENTER + "/" + type.getSlug() + "\"");
        }
    }

    @Test
    void dashboardQuickLaunchEndsWithAllTypesAfterFiveCommonApplications() throws Exception {
        var section = java.util.regex.Pattern.compile("(?s)<section class=\"shortcuts panel\">(.*?)</section>")
                .matcher(page("/dashboard"));
        assertThat(section.find()).isTrue();
        String shortcuts = section.group(1);
        assertThat(shortcuts).containsOnlyOnce("全部类型").doesNotContain("/applications/new/room", "#quick-room")
                .containsSubsequence("href=\"/applications/drafts\"", "class=\"quick-grid\"",
                        "href=\"/applications/new/leave\"", "href=\"/applications/new/expense\"",
                        "href=\"/applications/new/trip\"", "href=\"/applications/new/procurement\"",
                        "href=\"/applications/new/seal\"", "href=\"/applications/new\"", "#quick-dashboard", "全部类型");
        assertThat(org.springframework.util.StringUtils.countOccurrencesOf(shortcuts, "class=\"quick-action\"")).isEqualTo(6);
    }

    @ParameterizedTest
    @EnumSource(ApplicationType.class)
    void dedicatedFormSupportsBookmarksAndOnlyRendersRelevantFields(ApplicationType type) throws Exception {
        String url = CENTER + "/" + type.getSlug();
        mvc.perform(get(CENTER).param("type", type.name())).andExpect(redirectedUrl(url));

        String html = page(url);
        if (type == ApplicationType.ROOM) {
            assertThat(html).contains(type.getLabel(), "id=\"eventForm\"", "action=\"/calendar/events\"",
                    "name=\"roomOnly\"", "name=\"roomId\"", "id=\"roomApproval\"", "id=\"roomFlow\"",
                    "name=\"submissionId\"", "name=\"flowRevision\"", "提交审批")
                    .doesNotContain("name=\"amount\"");
            return;
        }
        assertThat(html).contains(type.getLabel(), "action=\"" + url + "\"", "value=\"" + type.name() + "\"",
                "name=\"title\"", "name=\"priority\"", "name=\"reason\"", "id=\"flowPreview\"")
                .doesNotContain("type=\"radio\"");
        assertThat(html.contains("name=\"startDate\"")).isEqualTo(type.requiresPeriod());
        assertThat(html.contains("name=\"endDate\"")).isEqualTo(type.requiresPeriod());
        assertThat(html.contains("/webjars/imask/")).isEqualTo(type.requiresPeriod());
        assertThat(html.contains("/webjars/air-datepicker/")).isEqualTo(type.requiresPeriod());
        assertThat(html.contains("/js/date-range.js")).isEqualTo(type.requiresPeriod());
        assertThat(html.contains("class=\"money-control\"")).isEqualTo(type.requiresAmount());
        assertThat(html.contains("name=\"amount\"")).isEqualTo(type.requiresAmount());
    }

    @Test
    @WithUserDetails("zhangwei")
    void departmentLocatorLoadsItsPickerOnlyInInternalContacts() throws Exception {
        assertThat(page("/contacts")).contains("id=\"orgLocate\"", "/webjars/tom-select/");
        assertThat(page("/contacts?group=upstream")).doesNotContain("id=\"orgLocate\"", "/webjars/tom-select/");
    }

    @Test
    @WithUserDetails("admin")
    void managementFormsKeepValidationAndConfirmationTargets() throws Exception {
        assertThat(page("/employees/new")).contains("/js/validation.js", "/webjars/tom-select/",
                "pattern=\"[A-Za-z0-9_.\\-]{3,30}\"", "name=\"departmentId\"");
        assertThat(page("/departments/new")).contains("pattern=\"[A-Za-z0-9_\\-]{2,30}\"");
        assertThat(page("/employees")).contains("id=\"confirmDialog\"", "data-action=\"重置密码\"",
                "data-action=\"停用账号\"", "name=\"_csrf\"", "/reset-password", "/toggle");
        assertThat(page("/departments")).contains("data-action=\"删除部门\"", "data-confirm=", "/delete");
    }

    @Test
    void invalidAmountKeepsExpenseFormAndEnteredValues() throws Exception {
        String html = mvc.perform(post(CENTER + "/expense").with(csrf())
                        .param("type", "EXPENSE").param("title", "杭州差旅报销")
                        .param("reason", "客户现场调研交通费").param("amount", "-1"))
                .andExpect(status().isOk()).andExpect(view().name("applications/expense"))
                .andExpect(model().attributeHasFieldErrors("form", "amount"))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("杭州差旅报销", "客户现场调研交通费", "金额必须大于 0")
                .doesNotContain("请重新选择本次添加的附件");
    }

    @Test
    void invalidFieldsUseChineseFeedbackAndOnlyNewUploadsNeedReselection() throws Exception {
        var trip = mvc.perform(multipart(CENTER + "/trip").file("files", new byte[0]).with(csrf())
                        .param("type", "TRIP").param("title", "客户现场调研")
                        .param("reason", "华东客户现场调研").param("startDate", "2027-02-30"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("form", "startDate"))
                .andReturn().getResponse().getContentAsString();
        assertThat(trip).contains("请输入有效日期").doesNotContain("Failed to convert", "java.time", "请重新选择本次添加的附件");

        var expense = mvc.perform(multipart(CENTER + "/expense").file("files", new byte[]{1}).with(csrf())
                        .param("type", "EXPENSE").param("title", "杭州差旅报销")
                        .param("reason", "客户现场调研交通费").param("amount", "not-an-amount"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("form", "amount"))
                .andReturn().getResponse().getContentAsString();
        assertThat(expense).contains("请输入有效金额", "请重新选择本次添加的附件")
                .doesNotContain("Failed to convert", "BigDecimal");
    }

    @Test
    void errorPagesOfferRecoveryWithoutImplementationDetails() throws Exception {
        var bad = mvc.perform(get(CENTER + "/leave").param("date", "bad-date"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(bad).contains("请检查链接或填写的内容后重试").doesNotContain("请求参数", "服务端日志");
        var missing = mvc.perform(get("/missing-help-page"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(missing).contains("页面不存在", "返回工作台").doesNotContain("走丢", "企业员工 OA 审批管理系统");
    }

    @Test
    void invalidDateRangeKeepsTripPage() throws Exception {
        String html = mvc.perform(post(CENTER + "/trip").with(csrf()).param("type", "TRIP")
                        .param("title", "出差申请").param("reason", "客户现场调研")
                        .param("startDate", "2027-02-03").param("endDate", "2027-02-01"))
                .andExpect(view().name("applications/trip"))
                .andExpect(model().attribute("formError", "结束日期不能早于开始日期"))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("value=\"2027-02-03\"", "value=\"2027-02-01\"");
    }

    @Test
    void mismatchedTypeCannotSubmitThroughAnotherForm() throws Exception {
        mvc.perform(post(CENTER + "/leave").with(csrf()).param("type", "SEAL")
                        .param("title", "合同用印").param("reason", "项目合同用印"))
                .andExpect(redirectedUrl(CENTER)).andExpect(flash().attributeExists("error"));
    }

    @Test
    void oldSubmissionEndpointStillWorks() throws Exception {
        mvc.perform(post(CENTER).with(csrf()).param("type", "SEAL")
                        .param("title", "合同用印").param("reason", "项目合同用印"))
                .andExpect(redirectedUrlPattern("/applications/*"))
                .andExpect(flash().attributeExists("success"));
    }

    @Test
    void roomIsMandatoryInApplicationCenterAndDisabledFlowStillAllowsOnlineMeetings(
            @Autowired WorkflowService workflow) throws Exception {
        var date = java.time.LocalDate.now().plusDays(5).toString();
        mvc.perform(post(CENTER + "/room").param("type", "ROOM").with(csrf()))
                .andExpect(redirectedUrl(CENTER + "/room"));
        mvc.perform(post("/calendar/events").with(csrf()).param("meeting", "true").param("roomOnly", "true")
                        .param("title", "项目进度同步").param("location", "线上会议")
                        .param("startDate", date).param("endDate", date).param("startTime", "11:00").param("endTime", "12:00"))
                .andExpect(view().name("calendar/form")).andExpect(model().attribute("formError", "请选择会议室"));
        workflow.getFlow(ApplicationType.ROOM).setEnabled(false);
        assertThat(page(CENTER + "/room")).contains("会议室预约流程暂未启用").doesNotContain("id=\"roomFlow\"");
        mvc.perform(post("/calendar/events").with(csrf()).param("meeting", "true").param("roomId", "1")
                        .param("title", "项目进度同步").param("startDate", date).param("endDate", date)
                        .param("startTime", "11:00").param("endTime", "12:00"))
                .andExpect(view().name("calendar/form")).andExpect(model().attributeExists("formError"));
        mvc.perform(post("/calendar/events").with(csrf()).param("meeting", "true").param("location", "线上会议")
                        .param("title", "项目进度同步").param("startDate", date).param("endDate", date)
                        .param("startTime", "11:00").param("endTime", "12:00"))
                .andExpect(redirectedUrlPattern("/calendar/events/*"));
    }

    @Test
    void disabledFlowIsUnavailableFromCenterAndDirectLink(@Autowired WorkflowService workflow) throws Exception {
        workflow.getFlow(ApplicationType.TRIP).setEnabled(false);
        assertThat(page(CENTER)).contains("流程未启用").doesNotContain("href=\"" + CENTER + "/trip\"");
        assertThat(page(CENTER + "/trip")).contains("该审批流程暂不可用", "disabled=\"disabled\"");
    }

    @Test
    void newFormsFollowTransfersButSubmittedApplicationsKeepTheirOwnerSnapshot(
            @Autowired com.example.flowoa.repository.EmployeeRepository employees,
            @Autowired com.example.flowoa.repository.ApprovalApplicationRepository applications) throws Exception {
        var employee = employees.findByUsername("zhangwei").orElseThrow();
        var old = applications.findTop5ByApplicantIdOrderByCreatedAtDesc(employee.getId()).get(0);
        String oldName = employee.getFullName();
        String department = employee.getDepartment().getName();
        employee.setFullName("调岗后姓名");
        employee.setDepartment(employees.findByUsername("lina").orElseThrow().getDepartment());
        employees.saveAndFlush(employee);
        assertThat(page(CENTER + "/leave")).contains("调岗后姓名", employee.getDepartment().getName());
        assertThat(page("/applications/" + old.getId())).contains(oldName + " · " + department);
    }

    @Test
    void employeesOnlySeePersonalTotals() throws Exception {
        assertThat(page("/dashboard")).contains("仅本人").doesNotContain("全公司", "在职员工");
    }

    @Test
    @WithUserDetails("finance")
    void financeGetsCompanyTotalsWithoutEmployeeOrCompanyListAccess() throws Exception {
        assertThat(page("/dashboard")).contains("全公司", "本月已通过")
                .doesNotContain("href=\"/employees\"", "scope=all", "全部申请");
        mvc.perform(get("/employees")).andExpect(status().isForbidden());
    }

    @Test
    void pollingReturnsBothCounters() throws Exception {
        assertThat(page("/api/notifications/unread-count")).contains("\"pending\":", "\"unread\":");
    }

    @Test
    @WithUserDetails("admin")
    void groupedDepartmentAndFlowListsRender() throws Exception {
        assertThat(page("/departments")).contains("技术部", "代理经理").doesNotContain("null 人");
        assertThat(page("/workflow")).contains("人事复核", "财务审核");
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void employeeCannotReadOrRegisterFinanceLedger() throws Exception {
        mvc.perform(get("/payments")).andExpect(status().isForbidden());
        mvc.perform(post("/payments/1").with(csrf()).param("receipt", "TEST123")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("manager")
    void reviewingExpenseDoesNotGrantReceiptDownload(
            @Autowired com.example.flowoa.service.ApplicationService service,
            @Autowired com.example.flowoa.repository.ApplicationFileRepository files,
            @Autowired com.example.flowoa.repository.EmployeeRepository employees) throws Exception {
        var form = new com.example.flowoa.dto.ApplicationForm();
        form.setSubmissionId(java.util.UUID.randomUUID());
        form.setType(ApplicationType.EXPENSE);
        form.setTitle("费用凭证权限");
        form.setAmount(java.math.BigDecimal.TEN);
        form.setReason("核对费用原始凭据");
        form.setFiles(java.util.List.of(new org.springframework.mock.web.MockMultipartFile(
                "files", "ticket.pdf", "application/pdf", "%PDF-1.4".getBytes())));
        var id = service.submit(employees.findByUsername("zhangwei").orElseThrow().getId(), form);
        var file = files.findAllByApplicationIdOrderById(id).getFirst();
        assertThat(page("/applications/" + id)).contains("费用凭证权限").doesNotContain("ticket.pdf");
        mvc.perform(get("/applications/" + id + "/files/" + file.getId())).andExpect(status().isForbidden());
    }
}
