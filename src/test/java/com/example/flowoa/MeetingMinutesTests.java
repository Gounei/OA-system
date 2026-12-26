package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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

import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingMinutesRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.MeetingMinutesService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:minutes;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@WithUserDetails("zhangwei")
class MeetingMinutesTests {
    @Autowired private EmployeeRepository employees;
    @Autowired private EmployeeService people;
    @Autowired private EventService calendar;
    @Autowired private MeetingMinutesService minutes;
    @Autowired private MeetingMinutesRepository editions;
    @Autowired private NotificationRepository notices;
    @Autowired private AuditLogRepository audit;
    private MockMvc mvc;
    private Long owner, guest, other, admin;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        owner = user("zhangwei");
        guest = user("manager");
        other = user("finance");
        admin = user("admin");
    }

    private Long user(String name) {
        return employees.findByUsername(name).orElseThrow().getId();
    }

    private Long schedule(boolean meeting) {
        var form = new EventForm();
        form.setMeeting(meeting);
        form.setInviteParticipants(true);
        form.setTitle("季度评审");
        form.setLocation("视频会议");
        form.setStartDate(LocalDate.now().plusWeeks(2));
        form.setEndDate(form.getStartDate());
        form.setStartTime("09:00");
        form.setEndTime("10:00");
        form.setGuestIds(List.of(guest, other));
        return calendar.save(owner, null, form);
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    @Transactional
    void ownerCanWriteAndPublishWithVersionChecksAndEscapedHtml() throws Exception {
        var id = schedule(true);
        var detail = "/calendar/events/" + id;
        var url = detail + "/minutes";
        assertThat(page(detail)).contains("href=\"" + url + "\"");
        assertThat(page(url)).contains("保存草稿", "发布纪要", "/tasks/new?meetingId=" + id);
        var revision = calendar.detail(id, owner).event().getRevision();
        mvc.perform(post(url).with(csrf()).param("eventRevision", Long.toString(revision))
                        .param("editVersion", "0").param("action", "draft").param("content", "内部待整理"))
                .andExpect(redirectedUrl(url));
        assertThat(page(url)).contains("内部待整理");
        var conflict = mvc.perform(post(url).with(csrf()).param("eventRevision", Long.toString(revision))
                        .param("editVersion", "0").param("action", "publish").param("content", "本地改动"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(conflict).contains("已更新", "本地改动").doesNotContain("value=\"publish\"");
        assertThat(minutes.read(id, owner, null).content()).isEqualTo("内部待整理");
        mvc.perform(post(url).with(csrf()).param("eventRevision", Long.toString(revision))
                        .param("editVersion", "1").param("action", "publish").param("content", "结论<script>alert(1)</script>"))
                .andExpect(redirectedUrl(url));
        assertThat(page(url)).contains("第 1 版", "修订纪要", "结论&lt;script&gt;").doesNotContain("结论<script>");
        assertThat(page(url + "?edit=true")).contains("发布新版本", "正在修订第 1 版");
    }

    @Test
    @Transactional
    @WithUserDetails("manager")
    void guestsOnlyReadPublishedRevisionsAndLoseAccessOnDeclineOrRemoval() throws Exception {
        var id = schedule(true);
        var url = "/calendar/events/" + id + "/minutes";
        long revision = calendar.detail(id, owner).event().getRevision();
        calendar.respond(id, other, revision, "DECLINED");
        minutes.save(id, owner, revision, 0, "初稿草案", false);
        assertThatThrownBy(() -> minutes.read(id, guest, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> minutes.save(id, guest, revision, 1, "代写", true)).isInstanceOf(BusinessException.class);
        minutes.save(id, owner, revision, 1, "确认方案一", true);
        minutes.save(id, owner, revision, 2, "私密修订", false);
        assertThat(page(url + "?edit=true")).contains("确认方案一").doesNotContain("私密修订", "保存草稿", "/tasks/new?");
        assertThatThrownBy(() -> minutes.read(id, guest, 2)).isInstanceOf(BusinessException.class);
        minutes.save(id, owner, revision, 3, "确认方案二", true);
        assertThat(page(url)).contains("确认方案二", "version=1");
        assertThat(page(url + "?version=1")).contains("确认方案一").doesNotContain("确认方案二");
        assertThat(notices.findByLinkAndType(url + "?version=2", NotificationType.SYSTEM)).singleElement().satisfies(n -> {
            assertThat(n.getRecipient().getId()).isEqualTo(guest);
            assertThat(n.getContent()).doesNotContain("确认方案二");
        });
        assertThat(audit.findAll()).filteredOn(a -> id.equals(a.getTargetId()) && a.getAction().contains("纪要"))
                .hasSize(4).allSatisfy(a -> assertThat(a.getDetail()).doesNotContain("确认方案一", "私密修订"));
        for (var outsider : List.of(admin, other)) {
            assertThatThrownBy(() -> minutes.read(id, outsider, 1)).isInstanceOf(BusinessException.class);
        }
        calendar.respond(id, guest, revision, "DECLINED");
        assertThatThrownBy(() -> minutes.read(id, guest, 1)).isInstanceOf(BusinessException.class);
        calendar.respond(id, guest, revision, "ACCEPTED");
        var updated = calendar.edit(id, owner);
        updated.setGuestIds(List.of(other));
        calendar.save(owner, id, updated);
        assertThatThrownBy(() -> minutes.read(id, guest, 2)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> minutes.save(id, owner, revision, 4, "覆盖", true)).hasMessageContaining("已更新");
    }

    @Test
    @Transactional
    void handoverKeepsPublishedHistoryAndDoesNotExposePreviousHostsDraft() {
        var id = schedule(true);
        long revision = calendar.detail(id, owner).event().getRevision();
        minutes.save(id, owner, revision, 0, "已公开", true);
        minutes.save(id, owner, revision, 1, "移交前个人拟稿", false);
        people.toggleEnabled(owner, admin, true, "transfer", guest);
        var latest = minutes.read(id, guest, null);
        assertThat(latest.owner()).isTrue();
        assertThat(latest.content()).isEqualTo("已公开");
        assertThatThrownBy(() -> minutes.read(id, owner, null)).isInstanceOf(BusinessException.class);
        minutes.save(id, guest, latest.event().getRevision(), latest.editVersion(), "接手人修订", true);
        assertThat(minutes.read(id, other, 1).content()).isEqualTo("已公开");
        assertThat(minutes.read(id, other, 2).content()).isEqualTo("接手人修订");
    }

    @Test
    @Transactional
    void blocksNonMeetingsCancellationsAndInvalidPublications() {
        var schedule = schedule(false);
        assertThatThrownBy(() -> minutes.read(schedule, owner, null)).isInstanceOf(BusinessException.class);
        var id = schedule(true);
        long revision = calendar.detail(id, owner).event().getRevision();
        assertThatThrownBy(() -> minutes.save(id, owner, revision, 0, "   ", false)).hasMessageContaining("请填写");
        assertThatThrownBy(() -> minutes.save(id, owner, revision, 0, "文".repeat(12001), true)).hasMessageContaining("12000");
        minutes.save(id, owner, revision, 0, "原始版", true);
        assertThatThrownBy(() -> minutes.save(id, owner, revision, 1, "原始版", true)).hasMessageContaining("重复发布");
        calendar.cancel(id, owner, revision);
        assertThatThrownBy(() -> minutes.save(id, owner, revision, 1, "重写", true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> minutes.read(id, guest, 1)).isInstanceOf(BusinessException.class);
    }

    @Test
    void concurrentFirstPublicationsHaveOnlyOneWinner() throws Exception {
        var id = schedule(true);
        long revision = calendar.detail(id, owner).event().getRevision();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var saves = List.of("结论 A", "结论 B").stream().map(content -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    minutes.save(id, owner, revision, 0, content, true);
                    return "已发布";
                } catch (BusinessException conflict) {
                    assertThat(conflict.getMessage()).contains("已更新");
                    return "已拦截";
                }
            })).toList();
            assertThat(List.of(saves.getFirst().get(15, TimeUnit.SECONDS), saves.getLast().get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("已发布", "已拦截");
        }
        assertThat(editions.history(id)).hasSize(1);
    }
}
