package com.example.flowoa;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.MeetingRoom;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.dto.ContactForm;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.ChineseCalendar;
import com.example.flowoa.service.ContactService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.ScheduleService;

@SpringBootTest(properties = "spring.datasource.url=${planner.test.url:jdbc:h2:mem:planner;MODE=MySQL;DATABASE_TO_LOWER=TRUE}")
@ActiveProfiles("test")
@Transactional
class PlannerTests {
    @Autowired private EventService events;
    @Autowired private ScheduleService schedule;
    @Autowired private MeetingRoomRepository rooms;
    @Autowired private EmployeeRepository employees;
    @Autowired private NotificationRepository notices;
    @Autowired private ContactService contacts;

    private final LocalDate day = LocalDate.now().plusYears(2).withDayOfMonth(12);

    private Long user(String username) {
        return employees.findByUsername(username).orElseThrow().getId();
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
        var id = events.save(owner, null, f);
        var slot = events.availability(other, null, f);
        assertThat(slot.occupied()).contains(roomId);
        assertThat(slot.busy()).containsExactly(user("manager"));
        assertThat(events.availability(owner, id, f).occupied()).isEmpty();
        assertThatThrownBy(() -> events.save(other, null, f)).hasMessageContaining("已被预订");
        assertThatThrownBy(() -> events.manageRoom(user("admin"), roomId, "", 0, false)).hasMessageContaining("未结束");
        f.setStartTime("10:00");
        f.setEndTime("11:00");
        assertThat(events.availability(other, null, f).busy()).isEmpty();
        events.save(other, null, f);
        f.setGuestIds(List.of(user("manager"), user("hr")));
        assertThatThrownBy(() -> events.save(owner, null, f)).hasMessageContaining("容量");
        f.setGuestIds(List.of(user("manager")));
        f.setStartTime("09:00");
        f.setEndTime("10:00");
        events.cancel(id, owner, 0);
        assertThat(events.availability(owner, null, f).occupied()).isEmpty();
        assertThat(events.save(other, null, f)).isNotNull();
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
}
