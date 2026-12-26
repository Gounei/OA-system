package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.repository.CalendarEventRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.WorkspaceSearchService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WorkspaceSearchTests {
    @Autowired private WorkspaceSearchService search;
    @Autowired private EmployeeRepository employees;
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private CalendarEventRepository calendar;
    @Autowired private EventService events;

    private OaUserDetails user(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    private List<String> urls(String name, String keyword, String type) {
        return search.search(user(name), keyword, type, 0).sections().stream()
                .flatMap(section -> section.items().stream()).map(WorkspaceSearchService.Row::url).toList();
    }

    @Test
    void applicationScopeTracksActivationHistoryAndCancellation() {
        var owner = user("zhangwei");
        var manager = user("manager");
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("西区调研差旅专项索引");
        form.setReason("高铁票报销私密说明");
        form.setAmount(new BigDecimal("360"));
        Long id = applications.submit(owner.getId(), form);
        String url = "/applications/" + id;
        for (String actor : List.of("zhangwei", "manager", "admin", "hr")) {
            assertThat(urls(actor, form.getTitle(), "applications")).containsExactly(url);
        }
        for (String actor : List.of("lina", "manager2", "finance")) {
            assertThat(search.search(user(actor), form.getTitle(), "all", 0).total()).isZero();
        }
        assertThat(urls("zhangwei", form.getReason(), "applications")).isEmpty();
        Long task = applications.detail(id, manager.getId()).getActionableTaskId();
        approvals.decide(task, manager.getId(), "approve", "");
        assertThat(urls("finance", form.getTitle(), "applications")).containsExactly(url);
        applications.withdraw(id, owner.getId());
        assertThat(urls("finance", form.getTitle(), "applications")).isEmpty();
        assertThat(urls("manager", form.getTitle(), "applications")).containsExactly(url);
    }

    @Test
    void onlyActiveParticipantsCanDiscoverMeetingsAndPrivateEventsStayPrivate() {
        Long owner = user("lina").getId();
        Long guest = user("zhangwei").getId();
        var meeting = new EventForm();
        meeting.setMeeting(true);
        meeting.setTitle("年度调研保密讨论");
        meeting.setLocation("闭门圆桌会议室");
        meeting.setStartDate(LocalDate.now().plusMonths(6));
        meeting.setEndDate(meeting.getStartDate());
        meeting.setStartTime("15:00");
        meeting.setEndTime("16:00");
        meeting.setGuestIds(List.of(guest));
        Long id = events.save(owner, null, meeting);
        String url = "/calendar/events/" + id;
        assertThat(urls("lina", meeting.getTitle(), "events")).containsExactly(url);
        assertThat(urls("zhangwei", meeting.getLocation(), "events")).containsExactly(url);
        assertThat(urls("admin", meeting.getTitle(), "events")).isEmpty();
        events.respond(id, guest, 0, "DECLINED");
        assertThat(urls("zhangwei", meeting.getTitle(), "events")).isEmpty();
        events.cancel(id, owner, events.detail(id, owner).event().getRevision());
        assertThat(urls("lina", meeting.getTitle(), "events")).isEmpty();
    }

    @Test
    void bulletinAndNoticeKeywordsLeadToOneMessageCenterApp() {
        for (String keyword : List.of("通知中心", "公告", "制度", "公告与制度", "通知")) {
            assertThat(urls("zhangwei", keyword, "apps")).containsExactly("/notifications");
        }
    }

    @Test
    void enabledDirectoryAndCatalogFollowCurrentAccess() {
        var colleague = user("lina");
        employees.findById(colleague.getId()).orElseThrow().setEmail("lina@flowoa.local");
        assertThat(urls("zhangwei", "LINA@flowoa.local", "people")).containsExactly("/chat/" + colleague.getId());
        assertThat(urls("lina", "李娜", "people")).containsExactly("/profile");
        assertThat(urls("zhangwei", "员工管理", "apps")).isEmpty();
        assertThat(urls("admin", "员工管理", "apps")).contains("/employees");
        assertThat(urls("admin", "付款台账", "apps")).isEmpty();
        assertThat(urls("finance", "付款台账", "apps")).contains("/payments");
        employees.findById(colleague.getId()).orElseThrow().setEnabled(false);
        assertThat(urls("zhangwei", "李娜", "people")).isEmpty();
        assertThatThrownBy(() -> search.search(colleague, "申请", "apps", 0))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithUserDetails("zhangwei")
    void countPagingLiteralWildcardsAndEscapedOutput(@Autowired WebApplicationContext context) throws Exception {
        var owner = user("zhangwei");
        var keyword = "调研!%_";
        for (int i = 0; i < 15; i++) {
            var event = new CalendarEvent();
            event.setOrganizer(employees.getReferenceById(i == 14 ? user("lina").getId() : owner.getId()));
            event.setTitle((i == 13 ? "调研!XY" : keyword) + i);
            event.setStartsAt(LocalDate.now().plusDays(i).atTime(10, 0));
            event.setEndsAt(event.getStartsAt().plusHours(1));
            event.setUpdatedAt(event.getStartsAt());
            calendar.save(event);
        }
        assertThat(search.search(owner, "  ", "all", 0).sections()).isEmpty();
        var overview = search.search(owner, keyword, "all", 0);
        assertThat(overview.total()).isEqualTo(13);
        assertThat(overview.sections().getFirst().items().getContent()).hasSize(4);
        assertThat(search.search(user("admin"), keyword, "events", 0).total()).isZero();
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String html = mvc.perform(get("/search").param("q", keyword).param("type", "events").param("page", "1"))
                .andExpect(status().isOk()).andExpect(view().name("search")).andReturn().getResponse().getContentAsString();
        assertThat(html).contains(keyword + "0", "共 13 条", "上一页").doesNotContain(keyword + "14", "调研!XY");
        String all = mvc.perform(get("/search").param("q", "请假")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(all).contains("请假申请", "/applications/new/leave");
        String escaped = mvc.perform(get("/search").param("q", "<script>bad()</script>")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(escaped).contains("没有匹配的结果").doesNotContain("<script>bad()</script>");
    }
}
