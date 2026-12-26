package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.CalendarEvent;

import jakarta.persistence.LockModeType;

public interface CalendarEventRepository extends JpaRepository<CalendarEvent, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CalendarEvent e where e.id = :id")
    Optional<CalendarEvent> lockById(Long id);

    String HOSTED = """
            e.organizer.id = :person and (e.meeting = true or exists
                (select g.id from MeetingInvite g where g.event = e))
            """;

    @Query("select count(e) from CalendarEvent e where e.cancelled = false and e.endsAt > :now and " + HOSTED)
    long countHosted(Long person, LocalDateTime now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CalendarEvent e where e.cancelled = false and e.endsAt > :now and ((" + HOSTED + """
            ) or exists (select i.id from MeetingInvite i where i.event = e and i.employee.id = :person))
            order by e.id
            """)
    List<CalendarEvent> lockForHandover(Long person, LocalDateTime now);

    @Query("""
            select e from CalendarEvent e where e.cancelled = false
            and e.startsAt < :until and e.endsAt > :since
            and (e.organizer.id = :person or exists (
                select i.id from MeetingInvite i where i.event = e and i.employee.id = :person
                and i.response <> 'DECLINED'))
            order by e.startsAt, e.id
            """)
    List<CalendarEvent> visible(Long person, LocalDateTime since, LocalDateTime until);

    @Query("""
            select distinct e.room.id from CalendarEvent e where e.cancelled = false
            and e.room is not null and e.startsAt < :until and e.endsAt > :since and e.id <> :exclude
            """)
    List<Long> occupied(LocalDateTime since, LocalDateTime until, Long exclude);

    boolean existsByRoomIdAndCancelledFalseAndEndsAtAfter(Long roomId, LocalDateTime after);

    @Query("""
            select distinct e.organizer.id from CalendarEvent e where e.cancelled = false
            and e.startsAt < :until and e.endsAt > :since and e.id <> :exclude and e.organizer.id in :ids
            """)
    List<Long> hosts(List<Long> ids, LocalDateTime since, LocalDateTime until, Long exclude);
}
