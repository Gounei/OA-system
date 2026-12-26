package com.example.flowoa.service;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.repository.ApprovalApplicationRepository;

@Service
public class ScheduleService {
    private final ApprovalApplicationRepository applications;

    public ScheduleService(ApprovalApplicationRepository applications) {
        this.applications = applications;
    }

    public record Day(LocalDate date, List<ApprovalApplication> events) {
        public String weekday() {
            return "一二三四五六日".substring(date.getDayOfWeek().getValue() - 1, date.getDayOfWeek().getValue());
        }
    }

    public List<Day> days(Long owner, LocalDate first, int count) {
        var events = applications.agenda(owner, first, first.plusDays(count - 1));
        return first.datesUntil(first.plusDays(count))
                .map(day -> new Day(day, events.stream()
                        .filter(a -> !day.isBefore(a.getStartDate()) && !day.isAfter(a.getEndDate())).toList()))
                .toList();
    }

    public boolean overlap(Long user, LocalDate start, LocalDate end) {
        return applications.conflicts(user, start, end) > 0;
    }
}
