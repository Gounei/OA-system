package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.EntityGraph;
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

    @EntityGraph(attributePaths = "room")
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

    @Query("""
            select count(e) > 0 from CalendarEvent e where e.room.id = :room and e.cancelled = false
            and e.startsAt < :until and e.endsAt > :since and e.id <> :exclude
            """)
    boolean conflicts(Long room, LocalDateTime since, LocalDateTime until, Long exclude);

    interface BusyPeriod {
        LocalDateTime getStartsAt();
        LocalDateTime getEndsAt();
    }

    // 查一周的共同占用区间，避免逐人、逐时段执行查询。
    @Query("""
            select e.startsAt as startsAt, e.endsAt as endsAt from CalendarEvent e
            where e.id <> :exclude and e.cancelled = false and e.startsAt < :until and e.endsAt > :since
              and (e.organizer.id in :people or e.room.id = :roomId or exists (
                  select i.id from MeetingInvite i where i.event = e and i.employee.id in :people
                  and i.response <> 'DECLINED'))
            order by e.startsAt
            """)
    List<BusyPeriod> busyPeriods(List<Long> people, Long roomId, LocalDateTime since, LocalDateTime until, Long exclude);

    interface Booking {
        LocalDateTime getStartsAt();
        LocalDateTime getEndsAt();
        long getSeats();
    }

    // 资源管理员只能核对时段和占用人数，不返回会议标题、议程或参与名单。
    @Query("""
            select e.startsAt as startsAt, e.endsAt as endsAt, count(i.id) + 1 as seats
            from CalendarEvent e left join MeetingInvite i on i.event = e
            where e.room.id = :room and e.cancelled = false and e.endsAt > :now
            group by e.id, e.startsAt, e.endsAt
            having count(i.id) + 1 > :capacity
            order by e.startsAt
            """)
    List<Booking> overCapacity(Long room, LocalDateTime now, int capacity, org.springframework.data.domain.Pageable page);

    boolean existsByRoomIdAndCancelledFalseAndEndsAtAfter(Long roomId, LocalDateTime after);

    @Query("""
            select distinct e.organizer.id from CalendarEvent e where e.cancelled = false
            and e.startsAt < :until and e.endsAt > :since and e.id <> :exclude and e.organizer.id in :ids
            """)
    List<Long> hosts(List<Long> ids, LocalDateTime since, LocalDateTime until, Long exclude);
}
