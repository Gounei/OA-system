package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.EntityManager;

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
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.repository.RoomBookingRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.ChineseCalendar;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.MeetingSubmissionService;
import com.example.flowoa.service.TodoService;

@SpringBootTest
@ActiveProfiles("test")
@WithUserDetails("zhangwei")
@Transactional
class MeetingRescheduleTests {
    @Autowired private EventService events;
    @Autowired private MeetingSubmissionService submissions;
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private ChatService chat;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private EmployeeRepository employees;
    @Autowired private RoomBookingRepository bookings;
    @Autowired private NotificationRepository notices;
    @Autowired private TodoService todos;
    private MockMvc mvc;
    private OaUserDetails user;
    private Long owner, hr, guest, room, event;

    @BeforeEach
    void book(@Autowired WebApplicationContext context, @Autowired MeetingRoomRepository rooms) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        user = new OaUserDetails(employees.findByUsername("zhangwei").orElseThrow());
        owner = user.getId();
        hr = employees.findByUsername("hr").orElseThrow().getId();
        guest = employees.findByUsername("manager").orElseThrow().getId();
        room = rooms.findByEnabledTrueOrderByName().stream().filter(r -> r.getCapacity() >= 3)
                .findFirst().orElseThrow().getId();
        var day = LocalDate.now().plusYears(1);
        while (day.getDayOfWeek().getValue() > 5 || ChineseCalendar.of(day).workMark().equals("休")) day = day.plusDays(1);
        var f = new EventForm();
        f.setTitle("项目评审");
        f.setNotes("材料准备\r\n评审计划");
        f.setMeeting(true);
        f.setRoomId(room);
        f.setStartDate(day);
        f.setEndDate(day);
        f.setStartTime("09:00");
        f.setEndTime("10:00");
        f.setGuestIds(List.of(guest, hr));
        var initial = submissions.save(owner, null, f).applicationId();
        decide(initial, "approve");
        event = bookings.findById(initial).orElseThrow().getEventId();
    }

    private Long task(Long id) {
        return tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst().getId();
    }

    private void decide(Long id, String action) {
        approvals.decide(task(id), hr, action, "复核会议安排");
    }

    private Long change(String start, String end) {
        var form = events.edit(event, owner);
        form.setStartTime(start);
        form.setEndTime(end);
        return submissions.save(owner, event, form).applicationId();
    }

    private String detail(Long id) throws Exception {
        return mvc.perform(get("/applications/" + id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void expiredRoomCardLeadsToTheDetailWithoutQuickApproval(@Autowired EntityManager em) {
        var id = change("11:00", "12:00");
        var line = chat.history(hr, ChatService.APPROVALS, Long.MAX_VALUE).lines().stream()
                .filter(l -> l.result().applicationId().equals(id)).findFirst().orElseThrow();
        assertThat(line.result().taskId()).isEqualTo(task(id));
        assertThat(line.result().approveUntil()).isEqualTo(events.detail(event, owner).event().getEndsAt()
                .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli());
        var yesterday = LocalDate.now().minusDays(1);
        em.createQuery("update RoomBooking b set b.startsAt = :start, b.endsAt = :end where b.applicationId = :id")
                .setParameter("start", yesterday.atTime(11, 0)).setParameter("end", yesterday.atTime(12, 0))
                .setParameter("id", id).executeUpdate();
        em.clear();
        var card = chat.approvalCards(hr, List.of(line.id())).lines().getFirst().result();
        assertThat(card.holdError()).contains("预约时间已过");
        assertThat(card.taskId()).isNull();
        assertThat(card.approveUntil()).isNull();
        assertThat(card.canOpen()).isTrue();
        assertThatThrownBy(() -> decide(id, "approve")).hasMessageContaining("预约时间已过");
    }

    @Test
    void expiredOriginalReleasesFutureSlotWithoutChangingHistory(@Autowired EntityManager em) throws Exception {
        var id = change("11:00", "12:00");
        var next = bookings.findById(id).orElseThrow().toForm();
        assertThat(events.availability(owner, null, next).occupied()).contains(room);
        // 仅移动原会议时间，保留数据库版本，模拟等待会议自然结束。
        var yesterday = LocalDate.now().minusDays(1);
        em.createQuery("update CalendarEvent e set e.startsAt = :start, e.endsAt = :end where e.id = :id")
                .setParameter("start", yesterday.atTime(9, 0)).setParameter("end", yesterday.atTime(10, 0))
                .setParameter("id", event).executeUpdate();
        em.clear();
        assertThat(bookings.pendingChangeId(event, LocalDateTime.now())).isEmpty();
        assertThat(events.availability(owner, null, next).occupied()).doesNotContain(room);
        assertThat(detail(id)).contains("原会议已结束", "新建会议室预约").doesNotContain("/remind");
        assertThatThrownBy(() -> decide(id, "approve")).hasMessageContaining("原会议已结束");
        assertThatThrownBy(() -> decide(id, "return")).hasMessageContaining("无法补正");
        assertThatThrownBy(() -> submissions.save(owner, event, next)).hasMessageContaining("原会议已结束");
        assertThatThrownBy(() -> events.cancel(event, owner, next.getRevision())).hasMessageContaining("会议已结束");
        assertThat(events.detail(event, owner).event().isCancelled()).isFalse();
        assertThat(events.detail(event, owner).event().getEndsAt()).isEqualTo(yesterday.atTime(10, 0));
        assertThat(bookings.findById(id).orElseThrow().getEventId()).isNull();
    }

    @Test
    void savingUnchangedMeetingKeepsRevisionRepliesAndHold() {
        var id = change("10:30", "11:30");
        var same = events.edit(event, owner);
        events.respond(event, guest, same.getRevision(), "ACCEPTED");
        var link = "/calendar/events/" + event;
        int before = notices.findByLinkAndType(link, NotificationType.SYSTEM).size();
        var updated = events.detail(event, owner).event().getUpdatedAt();
        same.setGuestIds(List.of(hr, guest));
        same.setNotes("材料准备\n评审计划");
        same.setTitle(" " + same.getTitle() + " ");
        assertThat(submissions.save(owner, event, same).eventId()).isEqualTo(event);
        assertThat(events.edit(event, owner).getRevision()).isEqualTo(same.getRevision());
        assertThat(events.detail(event, owner).event().getUpdatedAt()).isEqualTo(updated);
        assertThat(events.detail(event, guest).mine().getResponse()).isEqualTo("ACCEPTED");
        assertThat(notices.findByLinkAndType(link, NotificationType.SYSTEM)).hasSize(before);
        assertThat(bookings.pendingChangeId(event, LocalDateTime.now())).contains(id);
        decide(id, "approve");
        assertThat(events.edit(event, owner).getStartTime()).isEqualTo("10:30");
    }

    @Test
    void onlyTheOriginalMeetingEditorExcludesItsOverlappingChange() {
        var id = change("09:30", "10:30");
        var slot = events.edit(event, owner);
        assertThat(events.availability(owner, event, slot).occupied()).doesNotContain(room);
        assertThat(events.suggestions(owner, event, slot).getFirst().start().toString()).isEqualTo("09:00");
        slot.setGuestIds(List.of());
        slot.setStartTime("10:00");
        slot.setEndTime("10:30");
        assertThat(events.availability(owner, null, slot).occupied()).contains(room);
        assertThat(events.availability(guest, null, slot).occupied()).contains(room);
        assertThatThrownBy(() -> events.availability(guest, event, slot)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> submissions.save(owner, event, slot)).hasMessageContaining("先撤回");
        assertThatThrownBy(() -> submissions.save(guest, null, slot)).hasMessageContaining("已被预订");
        assertThat(bookings.pendingChangeId(event, LocalDateTime.now())).contains(id);
    }

    @Test
    void editingFromAnOldTabCannotSilentlyReleaseANewerChange() {
        var stale = events.edit(event, owner);
        var id = change("11:00", "12:00");
        assertThat(submissions.save(owner, event, stale).eventId()).isEqualTo(event);
        stale.setNotes("另一个标签页保存的资料");
        assertThatThrownBy(() -> submissions.save(owner, event, stale)).hasMessageContaining("新的改签申请");
        assertThat(events.edit(event, owner).getPendingChangeId()).isEqualTo(id);
        assertThat(events.edit(event, owner).getNotes()).isNotEqualTo(stale.getNotes());
        assertThat(bookings.pendingChangeId(event, LocalDateTime.now())).contains(id);
    }

    @Test
    void invalidChangeCannotSendReminders() throws Exception {
        var id = change("11:00", "12:00");
        assertThat(detail(id)).contains("/" + id + "/remind");
        var original = events.edit(event, owner);
        original.setTitle("更正会议名称");
        events.save(owner, event, original);
        assertThat(detail(id)).contains("原会议已变更").doesNotContain("/" + id + "/remind");
        assertThat(chat.history(hr, ChatService.APPROVALS, Long.MAX_VALUE).lines())
                .filteredOn(l -> id.equals(l.result().applicationId())).singleElement().satisfies(l -> {
                    assertThat(l.result().holdError()).contains("原会议已变更");
                    assertThat(l.result().taskId()).isNull();
                });
        int before = notices.approvalReminders(id, null).size();
        assertThatThrownBy(() -> applications.remind(id, owner, task(id))).hasMessageContaining("无法催办");
        assertThat(notices.approvalReminders(id, null)).hasSize(before);
        assertThat(tasks.findById(task(id)).orElseThrow().getRemindedAt()).isNull();
    }

    @Test
    void reopeningCorrectionUsesCurrentMeetingAndKeepsTheProposedSlot() throws Exception {
        var id = change("11:00", "12:00");
        decide(id, "return");
        var original = events.edit(event, owner);
        original.setTitle("最新评审议题");
        original.setNotes("请携带技术文档");
        events.save(owner, event, original);
        var page = mvc.perform(get("/applications/" + id + "/revise")).andExpect(status().isOk()).andReturn();
        assertThat(page.getResponse().getContentAsString()).contains("原会议已更新", "最新评审议题", "请携带技术文档");
        var form = (EventForm) page.getModelAndView().getModel().get("form");
        assertThat(form.getRevision()).isEqualTo(events.edit(event, owner).getRevision());
        assertThat(form.getStartTime()).isEqualTo("11:00");
        assertThat(form.getPreviousId()).isEqualTo(id);
        var next = submissions.save(owner, event, form).applicationId();
        decide(next, "approve");
        assertThat(events.edit(event, owner).getTitle()).isEqualTo("最新评审议题");
        assertThat(events.edit(event, owner).getStartTime()).isEqualTo("11:00");
        assertThat(bookings.findById(id).orElseThrow().getTitle()).isEqualTo("项目评审");
        assertThat(applications.detail(next, owner).getApplication().getPreviousId()).isEqualTo(id);
    }

    @Test
    void staleCorrectionCannotOverwriteAnEditMadeAfterOpeningTheForm() throws Exception {
        var id = change("11:00", "12:00");
        decide(id, "return");
        var page = mvc.perform(get("/applications/" + id + "/revise")).andExpect(status().isOk()).andReturn();
        var stale = (EventForm) page.getModelAndView().getModel().get("form");
        var current = events.edit(event, owner);
        current.setTitle("补正期间重新确认的议题");
        events.save(owner, event, current);
        assertThatThrownBy(() -> submissions.save(owner, event, stale)).hasMessageContaining("已变更");
        assertThat(events.edit(event, owner).getTitle()).isEqualTo(current.getTitle());
        assertThat(bookings.pendingChangeId(event, LocalDateTime.now())).isEmpty();
    }

    @Test
    void cancellingAfterReturnRetiresCorrectionButKeepsItsHistory() throws Exception {
        long before = todos.summary(user).correction();
        var id = change("11:00", "12:00");
        decide(id, "return");
        assertThat(todos.summary(user).correction()).isEqualTo(before + 1);
        assertThat(todos.overview(user, 20, "correction").items()).anyMatch(i -> i.id() == id.longValue());
        events.cancel(event, owner, events.edit(event, owner).getRevision());
        assertThat(todos.summary(user).correction()).isEqualTo(before);
        assertThat(todos.overview(user, 20).items()).noneMatch(i -> i.kind().equals("correction") && i.id() == id.longValue());
        assertThat(detail(id)).contains("原会议已取消", "新建会议室预约", "复核会议安排").doesNotContain("/" + id + "/revise");
    }
}
