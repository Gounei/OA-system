package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.HtmlUtils;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;

@SpringBootTest
@ActiveProfiles("test")
@WithUserDetails("zhangwei")
@Transactional
class ApplicationListTests {
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private EmployeeRepository employees;
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private ApprovalApplication create(String username, String title, LocalDateTime submitted) {
        var item = new ApprovalApplication();
        item.setApplicant(employees.findByUsername(username).orElseThrow());
        item.setType(ApplicationType.LEAVE);
        item.setTitle(title);
        item.setReason("申请查询测试");
        item.setCreatedAt(submitted.minusDays(1));
        item.setSubmittedAt(submitted);
        item.setPriority(Priority.NORMAL);
        item.setStatus(ApplicationStatus.PENDING);
        item.setCurrentStep(2);
        item.setTotalSteps(3);
        return applications.save(item);
    }

    private String html(String path) throws Exception {
        return mvc.perform(get(URI.create(path))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String href(String page, String className) {
        var matcher = Pattern.compile("<a class=\"" + className + "\"[^>]* href=\"([^\"]+)\"").matcher(page);
        assertThat(matcher.find()).as(className).isTrue();
        return HtmlUtils.htmlUnescape(matcher.group(1));
    }

    @Test
    void dateRangeUsesSubmissionTimeAndDoesNotExpandScope() throws Exception {
        var start = LocalDate.of(2033, 1, 1).atStartOfDay();
        create("zhangwei", "首日零时", start);
        create("zhangwei", "末日最后一秒", start.plusDays(2).minusNanos(1000));
        create("zhangwei", "次日零时", start.plusDays(2));
        create("lina", "其他员工申请", start);
        var page = html("/applications?scope=all&from=2033-01-01&to=2033-01-02&status=PENDING&type=LEAVE");
        assertThat(page).contains("首日零时", "末日最后一秒", "共 2 份申请")
                .doesNotContain("次日零时", "其他员工申请");
        assertThat(href(page, "cell-title")).doesNotContain("scope=all");
        assertThat(html("/applications?from=2033-01-03")).contains("次日零时").doesNotContain("首日零时");
        assertThat(html("/applications?from=2033-01-01&status=APPROVED")).contains("没有符合条件");
        assertThat(html("/applications?from=2033-01-01&type=TRIP")).contains("没有符合条件");
        assertThat(html("/applications?from=2033-01-02&to=2033-01-01"))
                .contains("结束日期不能早于开始日期").doesNotContain("首日零时");
        assertThat(html("/applications?to=2033-02-30"))
                .contains("请输入有效的提交日期").doesNotContain("首日零时");
    }

    @Test
    @WithUserDetails("admin")
    void listAndDetailKeepOnlyWhitelistedFiltersAndPage() throws Exception {
        var time = LocalDate.of(2032, 2, 29).atStartOfDay();
        var first = create("lina", "首项 A&B+C%_!", time);
        create("zhangwei", "不应匹配 A&B+C123!", time);
        for (int i = 0; i < 8; i++) create("zhangwei", "查阅 A&B+C%_! " + i, time);
        String params = "?scope=all&type=LEAVE&status=PENDING&keyword=A%26B%2BC%25_%21&from=2032-02-29&to=2032-02-29";
        var firstPage = html("/applications" + params);
        assertThat(firstPage).contains("共 9 份申请").doesNotContain("首项", "不应匹配");
        var secondPage = html("/applications" + params + "&page=1");
        assertThat(secondPage).contains("首项", "第 2 / 2 页");
        var detail = href(secondPage, "cell-title");
        assertThat(detail).isEqualTo("/applications/" + first.getId() + params + "&page=1");
        var back = href(html(detail + "&returnUrl=https://example.com&next=//example.com"), "back-link");
        assertThat(back).isEqualTo("/applications" + params + "&page=1");
        assertThat(html(back)).contains("首项", "第 2 / 2 页");
        assertThat(html("/applications" + params + "&page=100")).contains("第 2 / 2 页");
    }

    @Test
    void quickDatesUseCalendarDaysAndSupportClearing() throws Exception {
        var today = LocalDate.now().atStartOfDay();
        create("zhangwei", "七天前的申请", today.minusDays(7));
        create("zhangwei", "六天前的申请", today.minusDays(6));
        create("zhangwei", "当天的申请", today);
        assertThat(html("/applications?period=week")).contains("六天前的申请", "当天的申请").doesNotContain("七天前的申请");
        assertThat(html("/applications?period=today")).contains("当天的申请").doesNotContain("六天前的申请");
        assertThat(html("/applications?from=2099-08-01&period=any")).contains("七天前的申请");
        assertThat(html("/applications?period=previous")).contains(today.withDayOfMonth(1).minusMonths(1).toLocalDate().toString())
                .doesNotContain("当天的申请");
    }

    @Test
    void onlyTheActiveStageIsCountedIncludingCompletedVotes() throws Exception {
        var item = create("zhangwei", "阶段验证", LocalDateTime.now());
        for (var status : new TaskStatus[] {TaskStatus.APPROVED, TaskStatus.PENDING, TaskStatus.WAITING}) {
            var task = new ApprovalTask();
            task.setApplication(item);
            task.setApproverRole(Role.FINANCE);
            task.setStatus(status);
            task.setJoint(true);
            task.setStepName(status == TaskStatus.WAITING ? "尚未开始的终审" : "部门预算复核");
            task.setStepOrder(status == TaskStatus.WAITING ? 3 : 2);
            tasks.save(task);
        }
        assertThat(html("/applications?keyword=" + java.net.URLEncoder.encode("阶段验证", java.nio.charset.StandardCharsets.UTF_8)))
                .contains("部门预算复核", "会签 1/2", "第 2 / 3 级").doesNotContain("尚未开始的终审");
    }
}
