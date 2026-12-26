package com.example.flowoa.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.flowoa.repository.MeetingInviteRepository.Absence;
import com.example.flowoa.service.MeetingSuggestions.Option;

class MeetingSuggestionsTest {
    @Test
    void workingSaturdayIsAvailableButTheFollowingSpringFestivalIsNot() {
        var saturday = LocalDate.of(2026, 2, 14);
        var slots = MeetingSuggestions.find(saturday.atTime(16, 59), Duration.ofHours(1), List.of(), List.of());
        assertThat(slots).containsExactly(new Option(saturday, LocalTime.of(17, 0), LocalTime.of(18, 0)));
    }

    @Test
    void absenceBlocksInclusiveDatesAndSuggestionsNeverExtendBeyondSevenCalendarDays() {
        var first = LocalDate.of(2026, 3, 2);
        var absence = new Absence() {
            public LocalDate getFirstDay() { return first.minusDays(14); }
            public LocalDate getLastDay() { return first.plusDays(4); }
        };
        assertThat(MeetingSuggestions.find(first.atTime(9, 0), Duration.ofMinutes(30), List.of(), List.of(absence)))
                .isEmpty();
    }

    @Test
    void keepExactDurationAndRoundOnlyTheStartWithoutOverlappingOrCrossingLunch() {
        var day = LocalDate.of(2026, 3, 2);
        var slots = MeetingSuggestions.find(day.atTime(9, 31), Duration.ofMinutes(50), List.of(), List.of());
        assertThat(slots).containsExactly(
                new Option(day, LocalTime.of(10, 0), LocalTime.of(10, 50)),
                new Option(day, LocalTime.of(11, 0), LocalTime.of(11, 50)),
                new Option(day, LocalTime.of(13, 30), LocalTime.of(14, 20)));
    }
}
