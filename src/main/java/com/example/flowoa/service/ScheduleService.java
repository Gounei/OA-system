package com.example.flowoa.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.domain.MeetingInvite;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.CalendarEventRepository;
import com.example.flowoa.repository.MeetingInviteRepository;
import com.example.flowoa.repository.RoomBookingRepository;
import com.example.flowoa.repository.WorkTaskRepository;

@Service
public class ScheduleService {
    private final ApprovalApplicationRepository applications;
    private final CalendarEventRepository events;
    private final MeetingInviteRepository invites;
    private final WorkTaskRepository tasks;
    private final RoomBookingRepository bookings;

    public ScheduleService(ApprovalApplicationRepository applications, CalendarEventRepository events,
                           MeetingInviteRepository invites, WorkTaskRepository tasks, RoomBookingRepository bookings) {
        this.bookings = bookings;
        this.tasks = tasks;
        this.applications = applications;
        this.events = events;
        this.invites = invites;
    }

    public record Day(LocalDate date, ChineseCalendar chinese, List<Entry> events) {
        public String weekday() {
            return "一二三四五六日".substring(date.getDayOfWeek().getValue() - 1, date.getDayOfWeek().getValue());
        }
    }

    public record Entry(String title, String url, String kind, String label, String status, String venue,
                        LocalDateTime start, LocalDateTime end, boolean allDay) {
        private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M/d");
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

        public LocalDate getStartDate() { return start.toLocalDate(); }

        public String getTimeLabel() {
            if ("task".equals(kind)) return TIME.format(start) + " 截止";
            if (allDay) {
                var last = end.minusDays(1);
                return start.isEqual(last) ? "全天" : DAY.format(start) + " – " + DAY.format(last) + " 全天";
            }
            return (start.toLocalDate().equals(end.toLocalDate()) ? "" : DAY.format(start) + " ")
                    + TIME.format(start) + " – "
                    + (start.toLocalDate().equals(end.toLocalDate()) ? "" : DAY.format(end) + " ") + TIME.format(end);
        }

        static Entry from(ApprovalApplication a) {
            return new Entry(a.getTitle(), "/applications/" + a.getId(), a.getType().getSlug(), a.getType().getLabel(),
                    a.getStatus().getLabel(), null, a.getStartDate().atStartOfDay(),
                    a.getEndDate().plusDays(1).atStartOfDay(), true);
        }

        static Entry from(CalendarEvent e, MeetingInvite invitation, boolean shared) {
            String status = invitation != null ? invitation.getResponseLabel() : e.isMeeting() || shared ? "我发起的" : "仅自己";
            return new Entry(e.getTitle(), "/calendar/events/" + e.getId(), e.isMeeting() ? "meeting" : "personal",
                    e.isMeeting() ? "会议" : "日程", status, e.getVenue(), e.getStartsAt(), e.getEndsAt(), e.isAllDay());
        }
    }

    @Transactional(readOnly = true)
    public List<Day> days(Long owner, LocalDate first, int count) {
        LocalDate until = first.plusDays(count);
        var entries = new ArrayList<Entry>();
        applications.agenda(owner, first, until.minusDays(1)).stream().map(Entry::from).forEach(entries::add);
        bookings.pendingFor(owner, first.atStartOfDay(), until.atStartOfDay()).forEach(b ->
                entries.add(new Entry(b.getTitle(), "/applications/" + b.getApplicationId(), "meeting",
                        b.getOriginalEventId() == null ? "会议室预约" : "会议变更", "审批中",
                        b.getRoomName(), b.getStartsAt(), b.getEndsAt(), false)));
        var calendar = events.visible(owner, first.atStartOfDay(), until.atStartOfDay());
        Map<Long, MeetingInvite> responses = calendar.isEmpty() ? Map.of()
                : invites.findByEmployeeIdAndEventIn(owner, calendar).stream()
                    .collect(Collectors.toMap(i -> i.getEvent().getId(), i -> i));
        var own = calendar.stream().filter(e -> !e.isMeeting() && owner.equals(e.getOrganizer().getId())).toList();
        Set<Long> shared = own.isEmpty() ? Set.of() : invites.sharedIds(own);
        calendar.forEach(e -> entries.add(Entry.from(e, responses.get(e.getId()), shared.contains(e.getId()))));
        tasks.deadlines(owner, first.atStartOfDay(), until.atStartOfDay()).forEach(w -> {
            boolean subtask = !w.isReview() && !owner.equals(w.getAssignee().getId());
            entries.add(new Entry(w.getTitle(), "/tasks/" + w.getId(), "task", subtask ? "子任务" : "任务",
                    subtask ? "待处理" : w.getStatusLabel(), null, w.getDueAt(), w.getDueAt().plusNanos(1), false));
        });
        entries.sort(Comparator.comparing(Entry::start));
        // 按开始时间分配到实际覆盖的日期。结束时刻为开区间，午夜结束的日程不占下一天。
        var byDate = new HashMap<LocalDate, List<Entry>>();
        for (Entry entry : entries) {
            var start = entry.start().toLocalDate();
            var day = start.isBefore(first) ? first : start;
            while (day.isBefore(until) && day.atStartOfDay().isBefore(entry.end())) {
                byDate.computeIfAbsent(day, ignored -> new ArrayList<>()).add(entry);
                day = day.plusDays(1);
            }
        }
        return first.datesUntil(until).map(day -> new Day(day, ChineseCalendar.of(day),
                List.copyOf(byDate.getOrDefault(day, List.of())))).toList();
    }

    public long pendingInvites(Long actor) {
        return invites.countByEmployeeIdAndResponseAndEventCancelledFalseAndEventEndsAtAfter(actor, "PENDING", LocalDateTime.now());
    }

    public boolean overlap(Long user, LocalDate start, LocalDate end) {
        return applications.conflicts(user, start, end) > 0
                || !events.visible(user, start.atStartOfDay(), end.plusDays(1).atStartOfDay()).isEmpty();
    }
}
