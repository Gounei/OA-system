package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.domain.MeetingInvite;

public interface MeetingInviteRepository extends JpaRepository<MeetingInvite, Long> {
    List<MeetingInvite> findByEmployeeIdAndEventIn(Long employeeId, List<CalendarEvent> events);

    List<MeetingInvite> findByEventIdOrderById(Long id);

    Optional<MeetingInvite> findByEventIdAndEmployeeId(Long eventId, Long employeeId);

    @Query("""
            select i from MeetingInvite i where i.employee.id = :person and i.event.cancelled = false
            and i.event.endsAt > :now order by i.event.startsAt, i.id
            """)
    List<MeetingInvite> upcoming(Long person, LocalDateTime now);

    @Query("""
            select distinct i.employee.id from MeetingInvite i where i.employee.id in :ids
            and i.response <> 'DECLINED' and i.event.id <> :exclude and i.event.cancelled = false
            and i.event.startsAt < :until and i.event.endsAt > :since
            """)
    List<Long> busy(List<Long> ids, LocalDateTime since, LocalDateTime until, Long exclude);

    @Query("""
            select distinct a.applicant.id from ApprovalApplication a
            where a.applicant.id in :ids and a.startDate <= :last and a.endDate >= :first
            and a.status in (com.example.flowoa.domain.ApplicationStatus.PENDING,
                             com.example.flowoa.domain.ApplicationStatus.APPROVED)
            """)
    List<Long> travelling(List<Long> ids, java.time.LocalDate first, java.time.LocalDate last);

    interface Absence {
        java.time.LocalDate getFirstDay();
        java.time.LocalDate getLastDay();
    }

    @Query("""
            select a.startDate as firstDay, a.endDate as lastDay from ApprovalApplication a
            where a.applicant.id in :ids and a.startDate <= :last and a.endDate >= :first
              and a.status in (com.example.flowoa.domain.ApplicationStatus.PENDING,
                               com.example.flowoa.domain.ApplicationStatus.APPROVED)
            """)
    List<Absence> absences(List<Long> ids, java.time.LocalDate first, java.time.LocalDate last);

    long countByEmployeeIdAndEventCancelledFalseAndEventEndsAtAfter(Long employeeId, LocalDateTime now);

    long countByEmployeeIdAndResponseAndEventCancelledFalseAndEventEndsAtAfter(
            Long actor, String response, LocalDateTime now);

    @Query("select distinct i.event.id from MeetingInvite i where i.event in :events")
    Set<Long> sharedIds(List<CalendarEvent> events);
}
