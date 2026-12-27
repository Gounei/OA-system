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
               and (b.originalEvent is null or (e.cancelled = false and e.endsAt > :now
                    and e.organizer.id = b.application.applicant.id and e.revision = b.originalRevision))
            """;

    @EntityGraph(attributePaths = {"application", "application.applicant", "originalEvent"})
    Optional<RoomBooking> findByApplicationId(Long applicationId);

    @EntityGraph(attributePaths = {"application.applicant", "originalEvent.organizer"})
    List<RoomBooking> findByApplicationIdIn(List<Long> applicationIds);

    // 清理流程不能使用忙闲查询：已停用账号、过期或失效的改签仍可能有待审节点。
    String IN_REVIEW = """
             from RoomBooking b where b.application.status = com.example.flowoa.domain.ApplicationStatus.PENDING
            """;

    @Query("select count(b)" + IN_REVIEW + " and b.application.applicant.id = :actor")
    long countInReview(Long actor);

    @Query("select b.applicationId" + IN_REVIEW + " and b.application.applicant.id = :actor order by b.applicationId")
    List<Long> inReviewByApplicant(Long actor);

    // 预约快照的编号用逗号分隔，按完整编号匹配，防止员工 2 命中 12、20。
    @Query("select b.applicationId" + IN_REVIEW
            + " and locate(concat(',', :guest, ','), concat(',', b.guestIds, ',')) > 0 order by b.applicationId")
    List<Long> inReviewByGuest(String guest);

    @Query("select b.applicationId" + IN_REVIEW + " and b.originalEvent.id = :event order by b.applicationId")
    List<Long> inReviewByOriginal(Long event);

    default List<RoomBooking> pendingFor(Long actor, LocalDateTime from, LocalDateTime until) {
        return pendingFor(actor, from, until, LocalDateTime.now());
    }

    @EntityGraph(attributePaths = "application")
    @Query("select b" + PENDING + """
             and b.application.applicant.id = :actor and b.startsAt < :until and b.endsAt > :since
             order by b.startsAt, b.applicationId
            """)
    List<RoomBooking> pendingFor(Long actor, LocalDateTime since, LocalDateTime until, LocalDateTime now);

    // 只有组织者编辑该原会议时，才与正式日程一起排除它的在审改签。
    String OTHER_MEETINGS = " and (e.id is null or e.id <> :excludeEvent)";

    @Query("select distinct b.room.id" + PENDING + OTHER_MEETINGS + " and b.startsAt < :until and b.endsAt > :since")
    List<Long> occupied(LocalDateTime since, LocalDateTime until, LocalDateTime now, Long excludeEvent);

    @Query("select b.startsAt as startsAt, b.endsAt as endsAt" + PENDING + OTHER_MEETINGS
            + " and b.room.id = :room and b.startsAt < :until and b.endsAt > :since")
    List<BusyPeriod> busyPeriods(Long room, LocalDateTime since, LocalDateTime until, LocalDateTime now, Long excludeEvent);

    @Query("select count(b) > 0" + PENDING + """
             and b.room.id = :room and b.startsAt < :until and b.endsAt > :since and b.applicationId <> :exclude
            """)
    boolean conflicts(Long room, LocalDateTime since, LocalDateTime until, Long exclude, LocalDateTime now);

    @Query("select b.applicationId" + PENDING + " and e.id = :original")
    Optional<Long> pendingChangeId(Long original, LocalDateTime now);

    @Query("select count(b) > 0" + PENDING + " and b.room.id = :room")
    boolean hasHold(Long room, LocalDateTime now);

    @Query("select b.startsAt as startsAt, b.endsAt as endsAt, b.seats as seats" + PENDING
            + " and b.room.id = :room and b.seats > :capacity order by b.startsAt")
    List<Booking> overCapacity(Long room, LocalDateTime now, int capacity, Pageable page);

    Optional<RoomBooking> findFirstByEvent_IdAndApplication_StatusOrderByApplicationIdDesc(
            Long eventId, ApplicationStatus status);
}
