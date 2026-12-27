package com.example.flowoa;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.MeetingRoom;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ContactForm;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.repository.RoomBookingRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.ChineseCalendar;
import com.example.flowoa.service.ContactService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.MeetingSubmissionService;
import com.example.flowoa.service.RoomBookingService;
import com.example.flowoa.service.ScheduleService;
import com.example.flowoa.service.WorkflowService;

@SpringBootTest(properties = "spring.datasource.url=${planner.test.url:jdbc:h2:mem:planner;MODE=MySQL;DATABASE_TO_LOWER=TRUE}")
@ActiveProfiles("test")
@Transactional
class PlannerTests {
    @Autowired private EventService events;
    @Autowired private ScheduleService schedule;
    @Autowired private MeetingSubmissionService submissions;
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private RoomBookingRepository bookings;
    @Autowired private RoomBookingService reservations;
    @Autowired private MeetingRoomRepository rooms;
    @Autowired private EmployeeRepository employees;
    @Autowired private NotificationRepository notices;
    @Autowired private ContactService contacts;
    @Autowired private ChatService chat;
    @Autowired private WorkflowService workflows;

    private final LocalDate day = LocalDate.now().plusYears(2).withDayOfMonth(12);

    private Long user(String username) {
        return employees.findByUsername(username).orElseThrow().getId();
    }

    private Long submit(Long actor, Long eventId, EventForm form) {
        form.setSubmissionId(UUID.randomUUID());
        return submissions.save(actor, eventId, form).applicationId();
    }

    private void decide(Long applicationId, String action) {
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(applicationId).getFirst();
        approvals.decide(task.getId(), user("hr"), action, "会议安排复核");
    }

    private Long approve(Long applicationId) {
        decide(applicationId, "approve");
        return bookings.findById(applicationId).orElseThrow().getEventId();
    }

    private EventForm form(boolean meeting) {
        var f = new EventForm();
        f.setMeeting(meeting);
        f.setTitle(meeting ? "进度评审" : "整理合同");
        f.setStartDate(day);
        f.setEndDate(day);
        f.setStartTime("09:00");
        f.setEndTime("10:00");
        f.setLocation("视频会议");
        if (meeting) f.setGuestIds(List.of(user("manager")));
        return f;
    }

    @Test
    void calendarClipsSpanningEventsAndExcludesMidnightEnd() {
        Long owner = user("zhangwei");
        var overnight = form(false);
        overnight.setTitle("跨日值班");
        overnight.setStartDate(day.minusDays(1));
        overnight.setEndDate(day.plusDays(1));
        overnight.setEndTime("00:00");
        events.save(owner, null, overnight);
        events.save(owner, null, form(false));

        var days = schedule.days(owner, day, 2);
        assertThat(days.getFirst().events()).extracting(ScheduleService.Entry::title)
                .containsExactly("跨日值班", "整理合同");
        assertThat(days.getLast().events()).isEmpty();
    }

    @Test
    void approvalHoldsOnlyTheRoomAndPublishesOneMeetingAfterReview() {
        var owner = user("zhangwei");
        var guest = user("manager");
        var f = form(true);
        f.setRoomId(room(4));
        var before = notices.countByRecipientIdAndReadFalse(guest);
        var request = submit(owner, null, f);
        assertThat(bookings.findById(request).orElseThrow().getEventId()).isNull();
        assertThat(submissions.save(owner, null, f).applicationId()).isEqualTo(request);
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(request)).hasSize(1);
        assertThat(bookings.pendingFor(owner, day.atStartOfDay(), day.plusDays(1).atStartOfDay()))
                .extracting(b -> b.getApplicationId()).containsExactly(request);
        assertThat(bookings.pendingFor(guest, day.atStartOfDay(), day.plusDays(1).atStartOfDay())).isEmpty();
        assertThat(notices.countByRecipientIdAndReadFalse(guest)).isEqualTo(before);
        assertThat(schedule.days(guest, day, 1).getFirst().events()).isEmpty();
        assertThat(events.availability(owner, null, f).occupied()).contains(f.getRoomId());
        assertThat(events.availability(owner, null, f).busy()).isEmpty();
        var id = approve(request);
        assertThat(id).isNotNull();
        assertThat(reservations.forEvent(id).orElseThrow().getApplicationId()).isEqualTo(request);
        assertThat(bookings.pendingFor(owner, day.atStartOfDay(), day.plusDays(1).atStartOfDay())).isEmpty();
        assertThat(notices.findByLinkAndType("/calendar/events/" + id, NotificationType.SYSTEM))
                .extracting(n -> n.getRecipient().getId()).containsExactly(guest);
        assertThat(events.detail(id, guest).event().getTitle()).isEqualTo(f.getTitle());
        assertThat(submissions.save(owner, null, f).applicationId()).isEqualTo(request);
        f.setTitle("另一场会议");
        assertThatThrownBy(() -> submissions.save(owner, null, f)).hasMessageContaining("已经提交");
    }

    @Test
    void roomRouteUsesActualParticipantsAndDoesNotInviteAtIntermediateApproval() {
        var flow = workflows.toForm(ApplicationType.ROOM);
        flow.setThreshold("3");
        flow.setStepsText("人事行政复核|HR|ANY|BOTH\n大型会议复核|ADMIN|ANY|HIGH");
        workflows.update(ApplicationType.ROOM, flow, user("admin"));
        var owner = user("zhangwei");
        var admin = user("admin");
        var booking = form(true);
        booking.setRoomId(room(6));
        booking.setGuestIds(List.of(user("manager"), user("lina"), user("manager")));
        booking.setNotes("内部待讨论的具体议题");
        var id = submit(owner, null, booking);
        var app = applications.detail(id, owner).getApplication();
        assertThat(app.getRouteNote()).contains("3 ≥ 3 人");
        assertThat(app.getReason()).contains("09:00", "3 人").doesNotContain(booking.getNotes(), booking.getLocation());
        decide(id, "approve");
        assertThat(bookings.findById(id).orElseThrow().getEventId()).isNull();
        assertThat(schedule.days(user("lina"), day, 1).getFirst().events()).isEmpty();
        assertThat(events.availability(owner, null, booking).occupied()).contains(booking.getRoomId());
        approvals.decide(applications.detail(id, admin).getActionableTaskId(), admin, "approve", null);
        var event = bookings.findById(id).orElseThrow().getEventId();
        assertThat(events.detail(event, owner).guests()).hasSize(2);
        assertThat(events.detail(event, user("lina")).event().getNotes()).isEqualTo(booking.getNotes());
    }

    @Test
    void withdrawnRejectedAndReturnedRequestsImmediatelyReleaseTheRoom() {
        var owner = user("zhangwei");
        var f = form(true);
        f.setRoomId(room(4));
        for (var action : List.of("withdraw", "reject", "return")) {
            var request = submit(owner, null, f);
            assertThat(events.availability(owner, null, f).occupied()).contains(f.getRoomId());
            if ("withdraw".equals(action)) applications.withdraw(request, owner);
            else decide(request, action);
            assertThat(events.availability(owner, null, f).occupied()).doesNotContain(f.getRoomId());
            assertThat(bookings.findById(request).orElseThrow().getEventId()).isNull();
        }
    }

    @Test
    void pendingBookingCannotBeBypassedOrMadeInvalidByRoomAdministration() {
        var owner = user("zhangwei");
        var admin = user("admin");
        var f = form(true);
        var room = room(4);
        f.setRoomId(room);
        f.setGuestIds(List.of(user("finance"), user("manager")));
        submit(owner, null, f);
        assertThatThrownBy(() -> events.editRoom(admin, room, 0, "三楼会议室", 2)).hasMessageContaining("3 人");
        assertThatThrownBy(() -> events.manageRoom(admin, room, "", 0, false)).hasMessageContaining("未结束");
        assertThatThrownBy(() -> submit(admin, null, f)).hasMessageContaining("已被预订");
        assertThatThrownBy(() -> events.save(owner, null, f)).hasMessageContaining("预约流程");
        f.setMeeting(false);
        assertThatThrownBy(() -> submissions.save(owner, null, f)).hasMessageContaining("预订会议");
        assertThatThrownBy(() -> events.save(owner, null, f)).hasMessageContaining("预订会议");
    }

    @Test
    void timeOrGuestChangesKeepTheOriginalMeetingUntilApprovedAndThenReplaceItInPlace() {
        var owner = user("zhangwei");
        var guest = user("manager");
        var f = form(true);
        f.setRoomId(room(4));
        var id = approve(submit(owner, null, f));
        var edit = events.edit(id, owner);
        edit.setNotes("更新会议材料");
        assertThat(submissions.save(owner, id, edit).eventId()).isEqualTo(id);
        var change = events.edit(id, owner);
        change.setStartTime("11:00");
        change.setEndTime("12:00");
        var request = submit(owner, id, change);
        assertThat(events.edit(id, owner).getStartTime()).isEqualTo("09:00");
        assertThat(events.availability(owner, null, f).occupied()).contains(f.getRoomId());
        assertThat(events.availability(owner, null, change).occupied()).contains(f.getRoomId());
        assertThat(approve(request)).isEqualTo(id);
        assertThat(events.availability(owner, null, f).occupied()).isEmpty();
        assertThat(events.edit(id, owner).getStartTime()).isEqualTo("11:00");
        var participants = events.edit(id, owner);
        participants.setGuestIds(List.of(guest, user("finance")));
        var add = submit(owner, id, participants);
        assertThat(events.detail(id, guest).guests()).hasSize(1);
        assertThat(approve(add)).isEqualTo(id);
        assertThat(events.detail(id, guest).guests()).hasSize(2);
        assertThat(reservations.forEvent(id).orElseThrow().getApplicationId()).isEqualTo(add);
    }

    @Test
    void switchingRoomsKeepsBothHoldsUntilApprovalAndGoingOnlineReleasesTheBookedRoom() {
        var owner = user("zhangwei");
        var f = form(true);
        f.setRoomId(room(4));
        var id = approve(submit(owner, null, f));
        var change = events.edit(id, owner);
        var nextRoom = rooms.findByEnabledTrueOrderByName().stream()
                .filter(r -> !r.getId().equals(f.getRoomId())).findFirst().orElseThrow().getId();
        change.setRoomId(nextRoom);
        var request = submit(owner, id, change);
        assertThat(events.availability(owner, null, f).occupied()).contains(f.getRoomId(), nextRoom);
        assertThat(approve(request)).isEqualTo(id);
        assertThat(events.availability(owner, null, f).occupied()).contains(nextRoom).doesNotContain(f.getRoomId());
        var online = events.edit(id, owner);
        online.setRoomId(null);
        assertThat(submissions.save(owner, id, online).eventId()).isEqualTo(id);
        assertThat(events.availability(owner, null, f).occupied()).isEmpty();
    }

    @Test
    void approvalChecksParticipantsAgainBeforeIssuingInvitations() {
        var owner = user("zhangwei");
        var f = form(true);
        f.setRoomId(room(4));
        var request = submit(owner, null, f);
        employees.findByUsername("manager").orElseThrow().setEnabled(false);
        employees.flush();
        assertThatThrownBy(() -> approve(request)).hasMessageContaining("参与人已停用");
        assertThat(bookings.findById(request).orElseThrow().getEventId()).isNull();
    }

    @Test
    void cancellationReleasesTheRoomAndPendingChangeCannotRestoreTheMeeting() {
        var owner = user("zhangwei");
        var f = form(true);
        f.setRoomId(room(4));
        var id = approve(submit(owner, null, f));
        var change = events.edit(id, owner);
        change.setStartTime("11:00");
        change.setEndTime("12:00");
        var request = submit(owner, id, change);
        events.cancel(id, owner, change.getRevision());
        assertThat(events.availability(owner, null, f).occupied()).isEmpty();
        assertThat(events.availability(owner, null, change).occupied()).isEmpty();
        assertThat(applications.detail(request, owner).getApplication().getStatus()).isEqualTo(ApplicationStatus.WITHDRAWN);
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(request))
                .isNotEmpty().allMatch(task -> task.getStatus() == TaskStatus.CANCELLED);
        assertThat(notices.approvalReminders(request, null)).isEmpty();
        assertThatThrownBy(() -> approve(request)).hasMessageContaining("已处理");
    }

    @Test
    void roomCapacityProtectsExistingBookingsAndVersion() {
        var id = room(6);
        var f = form(true);
        f.setRoomId(id);
        f.setGuestIds(List.of(user("manager"), user("finance")));
        approve(submit(user("zhangwei"), null, f));
        Long admin = user("admin");
        events.editRoom(admin, id, 0, "东楼三层", 3);
        rooms.flush();
        assertThatThrownBy(() -> events.editRoom(admin, id, 0, "旧窗口", 8)).hasMessageContaining("已更新");
        assertThatThrownBy(() -> events.editRoom(admin, id, 1, "新名称", 2))
                .hasMessageContaining("3 人").hasMessageNotContaining(f.getTitle());
        assertThat(rooms.findById(id).orElseThrow().getName()).isEqualTo("东楼三层");
        assertThatThrownBy(() -> events.editRoom(user("manager"), id, 1, "新名称", 5)).isInstanceOf(BusinessException.class);
    }

    @Test
    void meetingOptionsRespectTheOrganiserGuestsRoomAndExistingMeeting() {
        var host = user("zhangwei");
        var guest = user("manager");
        var other = user("finance");
        var room = room(4);
        var requested = form(true);
        var target = day;
        while (target.getDayOfWeek().getValue() > 5 || ChineseCalendar.of(target).workMark().equals("休"))
            target = target.plusDays(1);
        requested.setStartDate(target);
        requested.setEndDate(target);
        requested.setRoomId(room);
        var booking = form(true);
        booking.setStartDate(target);
        booking.setEndDate(target);
        booking.setGuestIds(List.of());
        booking.setRoomId(room);
        var request = submit(other, null, booking);
        assertThat(events.suggestions(host, null, requested).getFirst().start().toString()).isEqualTo("10:00");
        var id = approve(request);
        var privateEvent = form(false);
        privateEvent.setStartDate(target);
        privateEvent.setEndDate(target);
        privateEvent.setStartTime("10:00");
        privateEvent.setEndTime("10:40");
        events.save(guest, null, privateEvent);
        var slots = events.suggestions(host, null, requested);
        assertThat(slots).hasSize(3);
        assertThat(slots.getFirst().date()).isEqualTo(target);
        assertThat(slots.getFirst().start().toString()).isEqualTo("11:00");
        assertThat(slots.getFirst().end().toString()).isEqualTo("12:00");
        assertThat(slots.get(1).start().toString()).isEqualTo("13:30");
        assertThat(events.suggestions(other, id, booking).getFirst().start().toString()).isEqualTo("09:00");
        assertThatThrownBy(() -> events.suggestions(host, id, requested)).isInstanceOf(BusinessException.class);
        requested.setEndTime("15:30");
        assertThatThrownBy(() -> events.suggestions(host, null, requested)).hasMessageContaining("手动");
    }

    private Long room(int size) {
        var room = new MeetingRoom();
        room.setName("测试会议室");
        room.setCapacity(size);
        room.setEnabled(true);
        return rooms.save(room).getId();
    }

    @Test
    void lunarMonthLeapMonthNewYearEveSolarAndTraditionalFestivals() {
        assertThat(ChineseCalendar.of(LocalDate.of(2025, 7, 25)).lunar()).isEqualTo("闰六月初一");
        assertThat(ChineseCalendar.of(LocalDate.of(2026, 2, 16)).festivals()).contains("除夕");
        var spring = ChineseCalendar.of(LocalDate.of(2026, 2, 17));
        assertThat(spring.lunar()).isEqualTo("正月初一");
        assertThat(spring.caption()).isEqualTo("春节");
        assertThat(spring.workMark()).isEqualTo("休");
        assertThat(ChineseCalendar.of(LocalDate.of(2026, 2, 14)).workMark()).isEqualTo("班");
        assertThat(ChineseCalendar.of(LocalDate.of(2026, 4, 5)).term()).isEqualTo("清明");
        assertThat(ChineseCalendar.of(LocalDate.of(2026, 9, 25)).festivals()).contains("中秋节");
        assertThat(ChineseCalendar.of(LocalDate.of(2026, 10, 1)).festivals()).contains("国庆节");
    }

    @Test
    void privateEventsSpanDaysButDoNotGrantOtherUsersOrAdministratorsAccess() {
        var owner = user("zhangwei");
        var f = form(false);
        f.setAllDay(true);
        f.setGuestIds(List.of(user("manager")));
        f.setEndDate(day.plusDays(1));
        var id = events.save(owner, null, f);
        assertThat(schedule.days(owner, day, 3)).extracting(d -> d.events().size()).containsExactly(1, 1, 0);
        assertThat(schedule.overlap(owner, day, day)).isTrue();
        for (String name : List.of("manager", "admin")) {
            var other = user(name);
            assertThat(schedule.days(other, day, 1).getFirst().events()).isEmpty();
            assertThatThrownBy(() -> events.detail(id, other)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> events.cancel(id, other, 0)).isInstanceOf(BusinessException.class);
        }
        var revise = events.edit(id, owner);
        revise.setTitle("行程准备");
        events.save(owner, id, revise);
        assertThatThrownBy(() -> events.save(owner, id, revise)).hasMessageContaining("变更");
        events.cancel(id, owner, events.detail(id, owner).event().getRevision());
        assertThat(schedule.overlap(owner, day, day)).isFalse();
    }

    @Test
    void participantReplyRescheduleRevocationAndCancellationRespectOwnershipAndVersions() {
        var owner = user("zhangwei");
        var guest = user("manager");
        var other = user("finance");
        var f = form(true);
        f.setGuestIds(List.of(guest, guest, other));
        var id = events.save(owner, null, f);
        var url = "/calendar/events/" + id;
        assertThat(notices.findByLinkAndType(url, NotificationType.SYSTEM)).hasSize(2);
        assertThat(events.detail(id, owner).guests()).hasSize(2);
        assertThat(schedule.days(guest, day, 1).getFirst().events().getFirst().status()).isEqualTo("待回复");
        assertThatThrownBy(() -> events.edit(id, guest)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> events.respond(id, user("admin"), 0, "ACCEPTED")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> events.respond(id, guest, 0, "APPROVE")).isInstanceOf(BusinessException.class);
        events.respond(id, guest, 0, "ACCEPTED");
        events.respond(id, guest, 0, "ACCEPTED");
        assertThat(notices.findByLinkAndType(url, NotificationType.SYSTEM)).hasSize(3);
        events.respond(id, other, 0, "DECLINED");
        assertThat(schedule.days(other, day, 1).getFirst().events()).isEmpty();
        var edit = events.edit(id, owner);
        edit.setGuestIds(List.of(guest));
        edit.setStartTime("09:30");
        events.save(owner, id, edit);
        assertThat(events.detail(id, guest).mine().getResponse()).isEqualTo("PENDING");
        assertThatThrownBy(() -> events.detail(id, other)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> events.respond(id, guest, 0, "ACCEPTED")).hasMessageContaining("变更");
        var revision = events.detail(id, owner).event().getRevision();
        events.cancel(id, owner, revision);
        assertThat(schedule.days(guest, day, 1).getFirst().events()).isEmpty();
        assertThatThrownBy(() -> events.respond(id, guest, revision, "ACCEPTED")).hasMessageContaining("取消");
    }

    @Test
    void roomCapacityBusyIntervalsAndAdjacentBookings() {
        var owner = user("zhangwei");
        var other = user("finance");
        var f = form(true);
        var roomId = room(2);
        f.setRoomId(roomId);
        var id = approve(submit(owner, null, f));
        var slot = events.availability(other, null, f);
        assertThat(slot.occupied()).contains(roomId);
        assertThat(slot.busy()).containsExactly(user("manager"));
        assertThat(events.availability(owner, id, f).occupied()).isEmpty();
        assertThatThrownBy(() -> submit(other, null, f)).hasMessageContaining("已被预订");
        assertThatThrownBy(() -> events.manageRoom(user("admin"), roomId, "", 0, false)).hasMessageContaining("未结束");
        f.setStartTime("10:00");
        f.setEndTime("11:00");
        assertThat(events.availability(other, null, f).busy()).isEmpty();
        approve(submit(other, null, f));
        f.setGuestIds(List.of(user("manager"), user("hr")));
        assertThatThrownBy(() -> submit(owner, null, f)).hasMessageContaining("容量");
        f.setGuestIds(List.of(user("manager")));
        f.setStartTime("09:00");
        f.setEndTime("10:00");
        events.cancel(id, owner, 0);
        assertThat(events.availability(owner, null, f).occupied()).isEmpty();
        assertThat(approve(submit(other, null, f))).isNotNull();
    }

    @Test
    void refuseInvalidMeetingsAndTimes() {
        var owner = user("zhangwei");
        var form = form(true);
        form.setGuestIds(List.of());
        var solo = events.save(owner, null, form);
        assertThat(events.detail(solo, owner).guests()).isEmpty();
        form.setGuestIds(List.of(owner));
        assertThatThrownBy(() -> events.save(owner, null, form)).hasMessageContaining("本人");
        form.setGuestIds(List.of(-1L));
        assertThatThrownBy(() -> events.save(owner, null, form)).hasMessageContaining("不存在");
        form.setEndTime("09:00");
        assertThatThrownBy(() -> events.save(owner, null, form)).hasMessageContaining("晚于");
        form.setEndTime("24:90");
        assertThatThrownBy(() -> events.save(owner, null, form)).hasMessageContaining("时间");
        assertThatThrownBy(() -> events.manageRoom(owner, null, "虚拟会议室", 5, true)).isInstanceOf(BusinessException.class);
    }

    @Test
    void upstreamAndDownstreamRespectScopeSearchArchiveAndEditor() {
        var owner = user("zhangwei");
        var admin = user("admin");
        var colleague = user("manager");
        var external = user("lina");
        var f = new ContactForm();
        f.setCompany("远帆设备");
        f.setDirection("upstream");
        f.setName("林工");
        assertThatThrownBy(() -> contacts.save(owner, null, f)).hasMessageContaining("至少填写");
        f.setEmail("Sales@example.test");
        var id = contacts.save(owner, null, f).getId();
        assertThat(contacts.search(owner, "upstream", false, "sales", 0)).hasSize(1);
        assertThat(contacts.search(admin, "upstream", false, "林工", 0)).isEmpty();
        assertThat(contacts.recipients(admin)).isEmpty();
        assertThat(contacts.recipients(owner)).hasSize(1);
        assertThatThrownBy(() -> contacts.edit(admin, id)).isInstanceOf(BusinessException.class);
        var edit = contacts.edit(owner, id);
        edit.setVisibility("DEPARTMENT");
        contacts.save(owner, id, edit);
        if (!employees.findById(owner).orElseThrow().getDepartment().getId().equals(
                employees.findById(external).orElseThrow().getDepartment().getId())) {
            assertThat(contacts.search(external, "upstream", false, "远帆", 0)).isEmpty();
        }
        assertThat(contacts.search(colleague, "upstream", false, "远帆", 0)).hasSize(1);
        var stale = edit;
        assertThatThrownBy(() -> contacts.save(owner, id, stale)).hasMessageContaining("更新");
        edit = contacts.edit(owner, id);
        edit.setDirection("downstream");
        edit.setVisibility("COMPANY");
        var shared = contacts.save(owner, id, edit);
        assertThat(contacts.search(external, "upstream", false, "", 0)).isEmpty();
        assertThat(contacts.search(external, "downstream", false, "远帆", 0)).hasSize(1);
        assertThatThrownBy(() -> contacts.archive(external, id, shared.getRevision(), true)).isInstanceOf(BusinessException.class);
        contacts.archive(owner, id, shared.getRevision(), true);
        assertThat(contacts.search(owner, "downstream", false, "", 0)).isEmpty();
        assertThat(contacts.search(owner, "downstream", true, "", 0)).hasSize(1);
        assertThat(contacts.recipients(owner)).isEmpty();
        contacts.archive(owner, id, contacts.edit(owner, id).getRevision(), false);
        assertThat(contacts.search(owner, "downstream", false, "", 0)).hasSize(1);
    }

    @Test
    void allDayScheduleSupportsInvitingFromDirectoryRemovingGuestsAndReturningToPrivate() {
        var owner = user("zhangwei");
        var guest = user("manager");
        var third = user("finance");
        var f = form(false);
        f.setLocation("");
        f.setAllDay(true);
        f.setEndDate(day.plusDays(1));
        var id = events.save(owner, null, f);
        var edit = events.edit(id, owner);
        edit.setInviteParticipants(true);
        edit.setGuestIds(List.of(guest, guest));
        events.save(owner, id, edit);
        var detail = events.detail(id, guest);
        assertThat(detail.event().isMeeting()).isFalse();
        assertThat(detail.guests()).hasSize(1);
        assertThat(schedule.days(owner, day, 1).getFirst().events().getFirst().status()).isEqualTo("我发起的");
        assertThat(schedule.days(guest, day, 3)).extracting(d -> d.events().size()).containsExactly(1, 1, 0);
        assertThatThrownBy(() -> events.detail(id, third)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> events.edit(id, guest)).isInstanceOf(BusinessException.class);
        events.respond(id, guest, detail.event().getRevision(), "ACCEPTED");
        var reschedule = events.edit(id, owner);
        assertThat(reschedule.isInviteParticipants()).isTrue();
        reschedule.setStartDate(day.plusDays(1));
        events.save(owner, id, reschedule);
        assertThat(events.detail(id, guest).mine().getResponse()).isEqualTo("PENDING");
        var remove = events.edit(id, owner);
        remove.setGuestIds(List.of());
        remove.setInviteParticipants(false);
        events.save(owner, id, remove);
        assertThatThrownBy(() -> events.detail(id, guest)).isInstanceOf(BusinessException.class);
        assertThat(schedule.days(guest, day.plusDays(1), 1).getFirst().events()).isEmpty();
        assertThat(schedule.days(owner, day.plusDays(1), 1).getFirst().events().getFirst().status()).isEqualTo("仅自己");
    }

    @Test
    void timedScheduleCanBeDeclinedAndCancelledWithoutReservingARoom() {
        var owner = user("zhangwei");
        var guest = user("manager");
        var f = form(false);
        f.setLocation(null);
        f.setInviteParticipants(true);
        f.setGuestIds(List.of(guest));
        var id = events.save(owner, null, f);
        var revision = events.detail(id, owner).event().getRevision();
        events.respond(id, guest, revision, "DECLINED");
        assertThat(schedule.days(guest, day, 1).getFirst().events()).isEmpty();
        events.respond(id, guest, revision, "ACCEPTED");
        events.cancel(id, owner, revision);
        assertThat(events.detail(id, guest).event().isCancelled()).isTrue();
        assertThatThrownBy(() -> events.respond(id, guest, revision, "DECLINED")).isInstanceOf(BusinessException.class);
        assertThat(schedule.days(guest, day, 1).getFirst().events()).isEmpty();
    }

    @Test
    void chatScopesHistoryUnreadAndAcknowledgementsToBothParticipants() {
        var a = user("zhangwei");
        var b = user("manager");
        var admin = user("admin");
        long first = chat.send(a, b, "一", "first");
        assertThat(chat.send(a, b, "一", "first")).isEqualTo(first);
        long second = chat.send(a, b, "二", "second");
        chat.send(admin, b, "其他会话", "first");
        var initial = chat.sync(b, a, 0);
        assertThat(initial.chats()).extracting(c -> c.peer().id(), ChatService.Conversation::unread)
                .containsExactlyInAnyOrder(tuple(ChatService.COMPANY, 0L), tuple(ChatService.APPROVALS, 1L),
                        tuple(a, 2L), tuple(admin, 1L));
        assertThat(chat.unread(b)).isEqualTo(4);
        assertThat(initial.chats().getFirst().peer().name()).isEqualTo("全员群");
        assertThat(initial.batch().lines()).extracting(ChatService.Line::body).containsExactly("一", "二");
        assertThat(chat.history(admin, a, Long.MAX_VALUE).lines()).isEmpty();
        chat.read(admin, a, second);
        assertThat(chat.sync(a, b, 0).readThrough()).isZero();
        chat.read(b, a, first);
        assertThat(chat.sync(a, b, 0).readThrough()).isEqualTo(first);
        assertThat(chat.sync(b, a, first).batch().lines()).extracting(ChatService.Line::id).containsExactly(second);
        var rooms = chat.sync(b, null, 0).chats();
        assertThat(rooms.getFirst().peer().id()).isEqualTo(ChatService.COMPANY);
        assertThat(rooms).extracting(c -> c.peer().id(), ChatService.Conversation::unread)
                .containsExactlyInAnyOrder(tuple(ChatService.COMPANY, 0L), tuple(ChatService.APPROVALS, 1L),
                        tuple(a, 1L), tuple(admin, 1L));
        assertThat(chat.unread(b)).isEqualTo(3);
        chat.send(b, a, "收到", "reply");
        assertThat(chat.sync(a, null, 0).chats()).filteredOn(c -> c.peer().id().equals(b))
                .extracting(ChatService.Conversation::preview).containsExactly("收到");
    }

    @Test
    void chatWindowsAreOrderedAndRejectInvalidRecipientsOrDuplicateTokens() {
        var a = user("zhangwei");
        var b = user("manager");
        for (int n = 0; n < 43; n++) chat.send(a, b, "消息" + n, "line-" + n);
        var batch = chat.sync(b, a, 0).batch();
        assertThat(batch.more()).isTrue();
        assertThat(batch.lines()).hasSize(40);
        assertThat(chat.history(b, a, batch.lines().getFirst().id()).lines())
                .extracting(ChatService.Line::body).containsExactly("消息0", "消息1", "消息2");
        assertThatThrownBy(() -> chat.send(a, b, "重用", "line-0")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> chat.send(a, a, "给自己", "me")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> chat.send(a, b, " ", "blank")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> chat.send(a, b, "字".repeat(2001), "length")).isInstanceOf(BusinessException.class);
        employees.findById(b).orElseThrow().setEnabled(false);
        assertThatThrownBy(() -> chat.send(a, b, "停用", "disabled")).isInstanceOf(BusinessException.class);
    }
}
