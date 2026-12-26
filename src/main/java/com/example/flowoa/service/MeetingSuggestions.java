package com.example.flowoa.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.example.flowoa.repository.CalendarEventRepository.BusyPeriod;
import com.example.flowoa.repository.MeetingInviteRepository.Absence;

/** 给出同一批人员、同一会议室、相同持续时间的建议，只提供可选时段，不暴露冲突来源。 */
public final class MeetingSuggestions {
    private MeetingSuggestions() {}

    public record Option(LocalDate date, LocalTime start, LocalTime end) {}

    static List<Option> find(LocalDateTime from, Duration duration, List<BusyPeriod> periods, List<Absence> absences) {
        var first = from.toLocalDate();
        var away = new HashSet<LocalDate>();
        for (var absence : absences) {
            var start = absence.getFirstDay().isBefore(first) ? first : absence.getFirstDay();
            for (var day = start; day.isBefore(first.plusWeeks(1)) && !day.isAfter(absence.getLastDay()); day = day.plusDays(1)) {
                away.add(day);
            }
        }
        var options = new ArrayList<Option>();
        int cursor = 0;
        for (var day = first; day.isBefore(first.plusWeeks(1)); day = day.plusDays(1)) {
            if (away.contains(day) || !workDay(day)) continue;
            var close = day.atTime(18, 0);
            var next = day.atTime(9, 0);
            for (var start = next; !start.plus(duration).isAfter(close); start = start.plusMinutes(30)) {
                if (start.isBefore(from) || start.isBefore(next)) continue;
                var end = start.plus(duration);
                if (start.isBefore(day.atTime(13, 30)) && end.isAfter(day.atTime(12, 0))) continue;
                // 区间按开始时间排序，首个未结束的占用若在候选结束后才开始，后续也不可能相撞。
                while (cursor < periods.size() && !periods.get(cursor).getEndsAt().isAfter(start)) cursor++;
                if (cursor < periods.size() && periods.get(cursor).getStartsAt().isBefore(end)) continue;
                options.add(new Option(day, start.toLocalTime(), end.toLocalTime()));
                if (options.size() == 3) return options;
                next = end;
            }
        }
        return options;
    }

    private static boolean workDay(LocalDate date) {
        return switch (ChineseCalendar.of(date).workMark()) {
            case "班" -> true;
            case "休" -> false;
            default -> date.getDayOfWeek().getValue() <= 5;
        };
    }
}
