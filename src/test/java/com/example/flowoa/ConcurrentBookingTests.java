package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.repository.RoomBookingRepository;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.MeetingSubmissionService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:booking-test;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class ConcurrentBookingTests {
    @Autowired private MeetingSubmissionService submissions;
    @Autowired private EmployeeRepository employees;
    @Autowired private EventService events;
    @Autowired private ApprovalService approvals;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private RoomBookingRepository bookings;
    @Autowired private MeetingRoomRepository rooms;

    private EventForm form() {
        var f = new EventForm();
        f.setTitle("同一会议室并发预订");
        f.setMeeting(true);
        f.setStartDate(LocalDate.now().plusYears(1));
        f.setEndDate(f.getStartDate());
        f.setStartTime("10:00");
        f.setEndTime("11:00");
        f.setRoomId(rooms.findByEnabledTrueOrderByName().getFirst().getId());
        return f;
    }

    private void approve(Long application) {
        var approver = employees.findByUsername("hr").orElseThrow().getId();
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(application).getFirst();
        approvals.decide(task.getId(), approver, "approve", "确认预订");
    }

    @Test
    void aLaterEditInvalidatesAPendingChangeAndFailedApprovalRollsBack() {
        var host = employees.findByUsername("zhangwei").orElseThrow().getId();
        var f = form();
        f.setStartDate(f.getStartDate().plusDays(1));
        f.setEndDate(f.getStartDate());
        f.setGuestIds(List.of(employees.findByUsername("manager").orElseThrow().getId()));
        var original = submissions.save(host, null, f).applicationId();
        approve(original);
        var event = bookings.findById(original).orElseThrow().getEventId();
        var change = events.edit(event, host);
        change.setStartTime("14:00");
        change.setEndTime("15:00");
        var request = submissions.save(host, event, change).applicationId();
        assertThat(events.availability(host, null, change).occupied()).contains(f.getRoomId());
        var edit = events.edit(event, host);
        edit.setTitle("最新议题");
        assertThat(submissions.save(host, event, edit).eventId()).isEqualTo(event);
        assertThat(events.availability(host, null, change).occupied()).doesNotContain(f.getRoomId());
        assertThatThrownBy(() -> approve(request)).hasMessageContaining("变更");
        var latest = events.edit(event, host);
        assertThat(latest.getTitle()).isEqualTo("最新议题");
        assertThat(latest.getStartTime()).isEqualTo(f.getStartTime());
        assertThat(bookings.findById(request).orElseThrow().getEventId()).isNull();
        assertThat(tasks.findByApplicationIdOrderByStepOrderAsc(request).getFirst().getStatus().name())
                .isEqualTo("PENDING");
    }

    @Test
    void onlyOneOfTwoHostsCanReserveTheSameRoomForTheSameTime() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var requests = List.of("zhangwei", "finance").stream().map(name -> pool.submit(() -> {
                var actor = employees.findByUsername(name).orElseThrow().getId();
                var f = form();
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    assertThat(submissions.save(actor, null, f).applicationId()).isNotNull();
                    return "已保存";
                } catch (BusinessException ex) {
                    return ex.getMessage();
                }
            })).toList();
            assertThat(List.of(requests.getFirst().get(10, TimeUnit.SECONDS), requests.getLast().get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("已保存", "该会议室在所选时段已被预订，请更换会议室或时间");
        }
    }
}
