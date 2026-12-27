package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.repository.CalendarEventRepository.Booking;
import com.example.flowoa.repository.CalendarEventRepository.BusyPeriod;

public interface RoomBookingRepository extends JpaRepository<RoomBooking, Long> {
    // 预约单状态是唯一依据。改签期间原会照常保留，原会已取消或变更则旧改签不再占位。
    String PENDING = """
             from RoomBooking b left join b.originalEvent e
             where b.application.status = com.example.flowoa.domain.ApplicationStatus.PENDING
               and b.application.applicant.enabled = true and b.startsAt > :now
               and (b.originalEvent is null or (e.cancelled = false and e.revision = b.originalRevision))
            """;

    @EntityGraph(attributePaths = {"application", "application.applicant", "originalEvent"})
    Optional<RoomBooking> findByApplicationId(Long applicationId);

    default List<RoomBooking> pendingFor(Long actor, LocalDateTime from, LocalDateTime until) {
        return pendingFor(actor, from, until, LocalDateTime.now());
    }

    @EntityGraph(attributePaths = "application")
    @Query("select b" + PENDING + """
             and b.application.applicant.id = :actor and b.startsAt < :until and b.endsAt > :since
             order by b.startsAt, b.applicationId
            """)
    List<RoomBooking> pendingFor(Long actor, LocalDateTime since, LocalDateTime until, LocalDateTime now);

    @Query("select distinct b.room.id" + PENDING + " and b.startsAt < :until and b.endsAt > :since")
    List<Long> occupied(LocalDateTime since, LocalDateTime until, LocalDateTime now);

    @Query("select b.startsAt as startsAt, b.endsAt as endsAt" + PENDING
            + " and b.room.id = :room and b.startsAt < :until and b.endsAt > :since")
    List<BusyPeriod> busyPeriods(Long room, LocalDateTime since, LocalDateTime until, LocalDateTime now);

    @Query("select count(b) > 0" + PENDING + """
             and b.room.id = :room and b.startsAt < :until and b.endsAt > :since and b.applicationId <> :exclude
            """)
    boolean conflicts(Long room, LocalDateTime since, LocalDateTime until, Long exclude, LocalDateTime now);

    @Query("select count(b) > 0" + PENDING + " and e.id = :original")
    boolean hasChange(Long original, LocalDateTime now);

    @Query("select count(b) > 0" + PENDING + " and b.room.id = :room")
    boolean hasHold(Long room, LocalDateTime now);

    @Query("select b.startsAt as startsAt, b.endsAt as endsAt, b.seats as seats" + PENDING
            + " and b.room.id = :room and b.seats > :capacity order by b.startsAt")
    List<Booking> overCapacity(Long room, LocalDateTime now, int capacity, Pageable page);

    Optional<RoomBooking> findFirstByEvent_IdAndApplication_StatusOrderByApplicationIdDesc(
            Long eventId, ApplicationStatus status);
}
