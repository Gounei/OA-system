package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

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
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.service.EventService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:booking-test;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class ConcurrentBookingTests {
    @Autowired private EventService events;
    @Autowired private EmployeeRepository employees;
    @Autowired private MeetingRoomRepository rooms;

    @Test
    void onlyOneOfTwoHostsCanReserveTheSameRoomForTheSameTime() throws Exception {
        var f = new EventForm();
        f.setTitle("同一会议室并发预订");
        f.setMeeting(true);
        f.setStartDate(LocalDate.now().plusYears(1));
        f.setEndDate(f.getStartDate());
        f.setStartTime("10:00");
        f.setEndTime("11:00");
        f.setRoomId(rooms.findByEnabledTrueOrderByName().getFirst().getId());
        f.setGuestIds(List.of(employees.findByUsername("manager").orElseThrow().getId()));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var requests = List.of("zhangwei", "finance").stream().map(name -> pool.submit(() -> {
                var actor = employees.findByUsername(name).orElseThrow().getId();
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    events.save(actor, null, f);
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
