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
import java.time.LocalDateTime;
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

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.EmployeeEdit;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.*;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.MeetingSubmissionService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:handover;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@WithUserDetails("admin")
class CalendarHandoverTests {
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private EmployeeRepository employees;
    @Autowired private CalendarEventRepository events;
    @Autowired private MeetingInviteRepository invites;
    @Autowired private MeetingRoomRepository rooms;
    @Autowired private NotificationRepository notifications;
    @Autowired private AuditLogRepository audit;
    @Autowired private EventService calendar;
    @Autowired private EmployeeService people;
    @Autowired private MeetingSubmissionService submissions;
    @Autowired private ApprovalService approvals;
    @Autowired private ApplicationService documents;
    @Autowired private RoomBookingRepository bookings;

    private MockMvc mvc;
    private Long admin, host, other, successor;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = employee("admin").getId();
        host = employee("zhangwei").getId();
        other = employee("manager").getId();
        successor = employee("finance").getId();
    }

    private Employee employee(String username) {
        return employees.findByUsername(username).orElseThrow();
    }

    private EventForm form(boolean meeting, Long... guests) {
        var form = new EventForm();
        form.setTitle("未公开合作方案");
        form.setNotes("内部商谈纪要");
        form.setStartDate(LocalDate.now().plusYears(2));
        form.setEndDate(form.getStartDate());
        form.setStartTime("09:00");
        form.setEndTime("10:00");
        form.setMeeting(meeting);
        if (meeting) form.setRoomId(rooms.findByEnabledTrueOrderByName().getFirst().getId());
        form.setInviteParticipants(guests.length > 0);
        form.setGuestIds(List.of(guests));
        return form;
    }

    private Long bookRoom(Long... guests) {
        var applicationId = submissions.save(host, null, form(true, guests)).applicationId();
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(applicationId).getFirst();
        approvals.decide(task.getId(), employee("hr").getId(), "approve", "会议安排复核");
        return bookings.findById(applicationId).orElseThrow().getEventId();
    }

    private CalendarEvent event(Long id) {
        return events.findById(id).orElseThrow();
    }

    private void assertBookingWithdrawn(Long applicationId) {
        var request = applications.findById(applicationId).orElseThrow();
        assertThat(request.getStatus()).isEqualTo(ApplicationStatus.WITHDRAWN);
        assertThat(request.getCompletedAt()).isNotNull();
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(applicationId)).isNotEmpty().allSatisfy(task -> {
            assertThat(task.getStatus()).isEqualTo(TaskStatus.CANCELLED);
            assertThat(task.getHandledAt()).isNotNull();
        });
        assertThat(notifications.approvalReminders(applicationId, null)).isEmpty();
        assertThat(bookings.findById(applicationId).orElseThrow().getEventId()).isNull();
    }

    @Test
    @Transactional
    void disableClosesPendingRoomRequestAndReactivationDoesNotBlockReplacement() throws Exception {
        var request = form(true);
        var original = submissions.save(host, null, request).applicationId();
        assertThat(notifications.approvalReminders(original, null)).isNotEmpty();
        assertThat(calendar.availability(other, null, request).occupied()).contains(request.getRoomId());

        var url = "/employees/" + host + "/toggle";
        mvc.perform(post(url).with(csrf()).param("expectedEnabled", "true")
                        .param("revision", String.valueOf(employee("zhangwei").getRevision())))
                .andExpect(redirectedUrl("/employees?page=0"));
        assertThat(employee("zhangwei").isEnabled()).isFalse();
        assertBookingWithdrawn(original);
        assertThat(calendar.availability(other, null, request).occupied()).doesNotContain(request.getRoomId());

        var replacement = submissions.save(other, null, form(true)).applicationId();
        mvc.perform(post(url).with(csrf()).param("expectedEnabled", "false")
                        .param("revision", String.valueOf(employee("zhangwei").getRevision())))
                .andExpect(redirectedUrl("/employees?page=0"));
        assertThat(employee("zhangwei").isEnabled()).isTrue();
        assertBookingWithdrawn(original);
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(replacement).getFirst();
        approvals.decide(task.getId(), employee("hr").getId(), "approve", "会议安排复核");
        var meeting = bookings.findById(replacement).orElseThrow().getEventId();
        assertThat(event(meeting).getOrganizer().getId()).isEqualTo(other);
        assertThat(event(meeting).getRoom().getId()).isEqualTo(request.getRoomId());
        assertThat(bookings.hasHold(request.getRoomId(), LocalDateTime.now())).isFalse();
    }

    @Test
    @Transactional
    @WithUserDetails("zhangwei")
    void disablingGuestReturnsRequestClosesTasksAndAllowsCorrectedSubmission() throws Exception {
        var guest = employee("lina").getId();
        var draft = form(true, other, guest, successor);
        var id = submissions.save(host, null, draft).applicationId();
        var pending = tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst();
        assertThat(people.handoverPreview(guest, admin).guestReviews()).isEqualTo(1);
        assertThat(calendar.availability(other, null, form(true)).occupied()).contains(draft.getRoomId());
        people.toggleEnabled(guest, admin);
        var previous = documents.detail(id, host);
        assertThat(previous.getApplication().getStatus()).isEqualTo(ApplicationStatus.RETURNED);
        assertThat(previous.getRejectedTask().getComment()).contains("参会人已停用");
        assertThat(previous.getTasks()).allSatisfy(t -> {
            assertThat(t.getStatus()).isEqualTo(TaskStatus.CANCELLED);
            assertThat(t.getHandledAt()).isNotNull();
        });
        assertThat(notifications.approvalReminders(id, null)).isEmpty();
        assertThat(notifications.findByLinkAndType("/applications/" + id, NotificationType.APPROVAL))
                .anyMatch(n -> host.equals(n.getRecipient().getId()) && n.getContent().contains("核对参会名单"));
        assertThat(bookings.findById(id).orElseThrow().getGuestIds()).contains(guest);
        assertThat(bookings.findById(id).orElseThrow().getEventId()).isNull();
        assertThat(calendar.availability(other, null, form(true)).occupied()).doesNotContain(draft.getRoomId());
        assertThatThrownBy(() -> approvals.decide(pending.getId(), employee("hr").getId(), "approve", "通过"))
                .hasMessageContaining("已处理");
        var correction = mvc.perform(get("/applications/" + id + "/revise")).andExpect(status().isOk()).andReturn();
        assertThat(correction.getResponse().getContentAsString()).contains("请核对参会名单");
        var revised = (EventForm) correction.getModelAndView().getModel().get("form");
        assertThat(revised.getGuestIds()).containsExactly(other, successor);
        assertThat(revised.getPreviousId()).isEqualTo(id);
        var corrected = submissions.save(host, null, revised).applicationId();
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(corrected).getFirst();
        approvals.decide(task.getId(), employee("hr").getId(), "approve", "同意");
        var meeting = bookings.findById(corrected).orElseThrow().getEventId();
        assertThat(meeting).isNotNull();
        assertThat(invites.findByEventIdAndEmployeeId(meeting, guest)).isEmpty();
        assertThat(invites.findByEventIdAndEmployeeId(meeting, other)).isPresent();
    }

    @Test
    @Transactional
    void guestLeavingDuringRescheduleOnlyReleasesProposedSlot() {
        var guest = employee("lina").getId();
        var meeting = bookRoom(other, guest);
        var change = calendar.edit(meeting, host);
        change.setStartTime("11:00");
        change.setEndTime("12:00");
        var id = submissions.save(host, meeting, change).applicationId();
        people.toggleEnabled(guest, admin);
        assertThat(applications.findById(id).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.RETURNED);
        assertThat(event(meeting).isCancelled()).isFalse();
        assertThat(event(meeting).getStartsAt()).isEqualTo(change.getStartDate().atTime(9, 0));
        assertThat(invites.findByEventIdAndEmployeeId(meeting, guest)).isEmpty();
        assertThat(invites.findByEventIdAndEmployeeId(meeting, other)).isPresent();
        var replacement = form(true);
        replacement.setStartTime("11:00");
        replacement.setEndTime("12:00");
        assertThat(calendar.availability(other, null, replacement).occupied()).doesNotContain(change.getRoomId());
        assertThat(calendar.availability(other, null, form(true)).occupied()).contains(change.getRoomId());
        assertThat(submissions.save(other, null, replacement).applicationId()).isNotNull();
    }

    @Test
    @Transactional
    void reactivatingLegacyDisabledAccountClosesPreviouslyUnresolvedRoomRequest() {
        var original = submissions.save(host, null, form(true)).applicationId();
        // 模拟升级前已经停用、但审批单仍挂在待审状态的账号。
        var disabled = employee("zhangwei");
        disabled.setEnabled(false);
        employees.saveAndFlush(disabled);
        var replacement = submissions.save(other, null, form(true)).applicationId();
        assertThat(people.toggleEnabled(host, admin, false, null, null)).isTrue();
        assertBookingWithdrawn(original);
        assertThat(applications.findById(replacement).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.PENDING);
    }

    @Test
    @Transactional
    void transferFromListPreservesBookingAndAnswersButDoesNotDisclosePrivateInfo() throws Exception {
        Long meeting = bookRoom(successor, other);
        var oldVersion = event(meeting).getRevision();
        calendar.respond(meeting, other, oldVersion, "ACCEPTED");
        var edit = calendar.edit(meeting, host);
        edit.setStartTime("11:00");
        edit.setEndTime("12:00");
        var change = submissions.save(host, meeting, edit).applicationId();
        Long shared = calendar.save(host, null, form(false, other));
        Long personal = calendar.save(host, null, form(false));
        Long past = calendar.save(host, null, form(false, other));
        event(past).setStartsAt(LocalDateTime.now().minusDays(2));
        event(past).setEndsAt(LocalDateTime.now().minusDays(1));
        var preview = people.handoverPreview(host, admin);
        assertThat(preview.hosted()).isEqualTo(2);
        assertThat(preview.candidates()).extracting(Employee::getId).contains(successor).doesNotContain(host, admin);
        String url = "/employees/" + host + "/toggle";
        String html = mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("2 项未结束", "1 份在审会议室预约", "交接方式", "接手人", "取消全部安排", "name=\"_csrf\"")
                .doesNotContain("未公开合作方案", "内部商谈纪要");
        mvc.perform(post(url).with(csrf()).param("page", "2").param("expectedEnabled", "true")
                        .param("revision", String.valueOf(employee("zhangwei").getRevision()))
                        .param("calendarAction", "transfer").param("successorId", successor.toString()))
                .andExpect(redirectedUrl("/employees?page=2"));
        assertThat(employee("zhangwei").isEnabled()).isFalse();
        assertBookingWithdrawn(change);
        assertThat(event(meeting).getStartsAt()).isEqualTo(edit.getStartDate().atTime(9, 0));
        assertThat(event(meeting).getOrganizer().getId()).isEqualTo(successor);
        assertThat(event(shared).getOrganizer().getId()).isEqualTo(successor);
        assertThat(event(meeting).getRevision()).isGreaterThan(oldVersion);
        assertThat(invites.findByEventIdAndEmployeeId(meeting, successor)).isEmpty();
        assertThat(invites.findByEventIdAndEmployeeId(meeting, other).orElseThrow().getResponse()).isEqualTo("ACCEPTED");
        assertThat(event(personal).getOrganizer().getId()).isEqualTo(host);
        assertThat(event(past).getOrganizer().getId()).isEqualTo(host);
        assertThat(event(meeting).isCancelled()).isFalse();
        assertThat(notifications.findByLinkAndType("/calendar/events/" + meeting, NotificationType.SYSTEM))
                .anySatisfy(n -> {
                    assertThat(n.getTitle()).contains("接手会议");
                    assertThat(n.getRecipient().getId()).isEqualTo(successor);
                });
        assertThat(audit.findAll()).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("转交会议");
            assertThat(log.getActor().getId()).isEqualTo(admin);
            assertThat(log.getDetail()).doesNotContain("未公开合作方案", "内部商谈纪要");
        });
        assertThatThrownBy(() -> calendar.detail(meeting, admin)).isInstanceOf(BusinessException.class);
    }

    @Test
    @Transactional
    void separateDisableFormExplicitCancellationReleasesRoomAndRemovesOnlyFutureInvites() throws Exception {
        var e = employee("zhangwei");
        Long meeting = bookRoom();
        Long incoming = calendar.save(other, null, form(false, host, successor));
        Long past = calendar.save(other, null, form(false, host));
        event(past).setStartsAt(LocalDateTime.now().minusDays(2));
        event(past).setEndsAt(LocalDateTime.now().minusDays(1));
        var url = "/employees/" + host + "/toggle";
        String html = mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("1 份未结束的邀请", "calendarAction").doesNotContain("未公开合作方案");
        mvc.perform(post(url).with(csrf()).param("expectedEnabled", "true")
                        .param("revision", String.valueOf(e.getRevision())).param("calendarAction", "cancel"))
                .andExpect(redirectedUrl("/employees?page=0"));
        assertThat(e.isEnabled()).isFalse();
        assertThat(event(meeting).isCancelled()).isTrue();
        assertThat(events.occupied(event(meeting).getStartsAt(), event(meeting).getEndsAt(), -1L))
                .doesNotContain(event(meeting).getRoom().getId());
        assertThat(invites.findByEventIdAndEmployeeId(incoming, host)).isEmpty();
        assertThat(invites.findByEventIdAndEmployeeId(incoming, successor)).isPresent();
        assertThat(invites.findByEventIdAndEmployeeId(past, host)).isPresent();
        assertThat(notifications.findByLinkAndType("/calendar/events/" + incoming, NotificationType.SYSTEM))
                .anyMatch(n -> n.getRecipient().getId().equals(other) && n.getTitle().contains("撤回"));
    }

    @Test
    @Transactional
    void noImplicitCancellationNoSelfTransferAndNoSilentReactivation() {
        Long shared = calendar.save(host, null, form(false, other));
        assertThatThrownBy(() -> people.toggleEnabled(host, admin)).hasMessageContaining("转交或取消");
        for (var id : List.of(host, admin, -1L)) {
            assertThatThrownBy(() -> people.toggleEnabled(host, admin, true, "transfer", id)).hasMessageContaining("在职同事");
        }
        assertThat(event(shared).isCancelled()).isFalse();
        assertThat(employee("zhangwei").isEnabled()).isTrue();
        people.toggleEnabled(host, admin, true, "cancel", null);
        assertThatThrownBy(() -> people.toggleEnabled(host, admin, true, "cancel", null)).hasMessageContaining("已变更");
        assertThat(employee("zhangwei").isEnabled()).isFalse();
    }

    @Test
    void blockedApprovalHandoverRollsBackCalendarNotificationsAndAccountTogether() {
        var shared = calendar.save(successor, null, form(false, other));
        var url = "/calendar/events/" + shared;
        var before = notifications.findByLinkAndType(url, NotificationType.SYSTEM).size();
        var task = new ApprovalTask();
        task.setApplication(applications.findTop5ByOrderByCreatedAtDesc().getFirst());
        task.setStepName("财务会签");
        task.setStepOrder(1);
        task.setApprover(employee("finance"));
        task.setApproverRole(Role.FINANCE);
        task.setStatus(TaskStatus.PENDING);
        task.setJoint(true);
        tasks.saveAndFlush(task);
        try {
            assertThatThrownBy(() -> people.toggleEnabled(successor, admin, true, "cancel", null))
                    .hasMessageContaining("会签");
            assertThat(employee("finance").isEnabled()).isTrue();
            assertThat(event(shared).isCancelled()).isFalse();
            assertThat(notifications.findByLinkAndType(url, NotificationType.SYSTEM)).hasSize(before);
            assertThat(audit.findAll()).noneMatch(log ->
                    "取消日程".equals(log.getAction()) && shared.equals(log.getTargetId()));
        } finally {
            tasks.deleteById(task.getId());
        }
    }

    @Test
    void disablingAnApplicantDuringFinalReviewCannotReviveTheBooking() throws Exception {
        var request = form(true, other);
        request.setStartDate(request.getStartDate().plusDays(2));
        request.setEndDate(request.getStartDate());
        var id = submissions.save(host, null, request).applicationId();
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(id).getFirst().getId();
        var hr = employee("hr").getId();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var approval = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    approvals.decide(task, hr, "approve", "确认预订");
                    return true;
                } catch (BusinessException ex) {
                    assertThat(ex.getMessage()).contains("已处理");
                    return false;
                }
            });
            var disable = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return people.toggleEnabled(host, admin, true, "cancel", null);
            });
            assertThat(disable.get(15, TimeUnit.SECONDS)).isFalse();
            if (approval.get(15, TimeUnit.SECONDS)) {
                assertThat(event(bookings.findById(id).orElseThrow().getEventId()).isCancelled()).isTrue();
            } else {
                assertBookingWithdrawn(id);
            }
            assertThat(people.toggleEnabled(host, admin)).isTrue();
            assertThat(calendar.availability(admin, null, request).occupied()).doesNotContain(request.getRoomId());
        } finally {
            if (!employee("zhangwei").isEnabled()) people.toggleEnabled(host, admin);
        }
    }

    @Test
    void disablingGuestDuringFinalReviewOnlyAllowsReturnOrAnUpdatedMeeting() throws Exception {
        var guest = employee("lina").getId();
        var request = form(true, guest, other);
        request.setStartDate(request.getStartDate().plusDays(6));
        request.setEndDate(request.getStartDate());
        var key = submissions.save(host, null, request).applicationId();
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(key).getFirst().getId();
        var hr = employee("hr").getId();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var decision = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    approvals.decide(task, hr, "approve", "确认预订");
                    return true;
                } catch (BusinessException ex) {
                    assertThat(ex.getMessage()).contains("已处理");
                    return false;
                }
            });
            var disable = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return people.toggleEnabled(guest, admin, true, "cancel", null);
            });
            assertThat(disable.get(15, TimeUnit.SECONDS)).isFalse();
            var approved = decision.get(15, TimeUnit.SECONDS);
            var room = bookings.findById(key).orElseThrow();
            assertThat(applications.findById(key).orElseThrow().getStatus())
                    .isEqualTo(approved ? ApplicationStatus.APPROVED : ApplicationStatus.RETURNED);
            if (approved) {
                assertThat(invites.findByEventIdAndEmployeeId(room.getEventId(), guest)).isEmpty();
                assertThat(invites.findByEventIdAndEmployeeId(room.getEventId(), other)).isPresent();
            } else {
                assertThat(room.getEventId()).isNull();
                request.setInviteParticipants(false);
                request.setGuestIds(List.of());
                assertThat(calendar.availability(other, null, request).occupied()).doesNotContain(room.getRoomId());
            }
        } finally {
            if (!employee("lina").isEnabled()) people.toggleEnabled(guest, admin);
            var meeting = bookings.findById(key).orElseThrow().getEventId();
            if (meeting != null) calendar.cancel(meeting, host, event(meeting).getRevision());
        }
    }

    @Test
    void concurrentBookingAndDisableCannotLeaveOrphanedEventsOrInvitations() throws Exception {
        var barrier = new CyclicBarrier(3);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var writes = List.of(host, other).stream().map(organizer -> pool.submit(() -> {
                var request = form(false, organizer.equals(host) ? other : host);
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    return calendar.save(organizer, null, request);
                } catch (BusinessException ex) {
                    assertThat(ex.getMessage()).containsAnyOf("账号不可用", "已停用");
                    return null;
                }
            })).toList();
            var disable = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return people.toggleEnabled(host, admin, true, "transfer", successor);
            });
            assertThat(disable.get(15, TimeUnit.SECONDS)).isFalse();
            var owned = writes.getFirst().get(15, TimeUnit.SECONDS);
            var invited = writes.getLast().get(15, TimeUnit.SECONDS);
            if (owned != null) assertThat(event(owned).getOrganizer().getId()).isEqualTo(successor);
            if (invited != null) assertThat(invites.findByEventIdAndEmployeeId(invited, host)).isEmpty();
            assertThat(events.countHosted(host, LocalDateTime.now())).isZero();
            assertThat(invites.upcoming(host, LocalDateTime.now())).isEmpty();
        } finally {
            if (!employee("zhangwei").isEnabled()) people.toggleEnabled(host, admin);
        }
    }

    @Test
    void staleProfileCannotReactivateDisabledEmployee() {
        var old = EmployeeEdit.Profile.of(employee("zhangwei"));
        try {
            people.toggleEnabled(host, admin, true, "cancel", null);
            assertThatThrownBy(() -> people.updateProfile(host, old, admin)).hasMessageContaining("账号状态已变更");
            assertThat(employee("zhangwei").isEnabled()).isFalse();
        } finally {
            if (!employee("zhangwei").isEnabled()) people.toggleEnabled(host, admin);
        }
    }
}
