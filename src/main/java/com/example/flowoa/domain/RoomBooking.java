package com.example.flowoa.domain;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import com.example.flowoa.dto.EventForm;

import jakarta.persistence.*;

/** 一张申请对应一份不可变的场地、时段和人员快照。只有终审通过才产生正式日程关联。 */
@Entity
@Table(name = "room_bookings", indexes = {
        @Index(columnList = "room_id,starts_at,ends_at"),
        @Index(columnList = "original_event_id"), @Index(columnList = "event_id")})
public class RoomBooking {
    @Id
    private Long applicationId;

    @MapsId
    @OneToOne(optional = false)
    @JoinColumn(name = "application_id")
    private ApprovalApplication application;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private MeetingRoom room;
    @Column(nullable = false, length = 60)
    private String roomName;
    @Column(nullable = false)
    private LocalDateTime startsAt;
    @Column(nullable = false)
    private LocalDateTime endsAt;
    @Column(nullable = false, length = 200)
    private String location;
    @Column(nullable = false, length = 1000)
    private String notes;
    @Column(nullable = false, length = 1050)
    private String guestIds;
    @Column(nullable = false, length = 3000)
    private String guestNames;
    @Column(nullable = false)
    private int seats;

    @ManyToOne(fetch = FetchType.LAZY)
    private CalendarEvent originalEvent;
    private Long originalRevision;
    @ManyToOne(fetch = FetchType.LAZY)
    private CalendarEvent event;

    @Transient
    private String title;

    protected RoomBooking() {}

    public RoomBooking(String title, MeetingRoom room, LocalDateTime startsAt, LocalDateTime endsAt,
                       String location, String notes, List<Employee> guests, CalendarEvent original) {
        this.title = title;
        this.room = room;
        this.roomName = room.getName();
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.location = location;
        this.notes = notes;
        this.guestIds = guests.stream().map(e -> e.getId().toString()).collect(Collectors.joining(","));
        this.guestNames = guests.stream().map(Employee::getFullName).collect(Collectors.joining("、"));
        this.seats = guests.size() + 1;
        this.originalEvent = original;
        this.originalRevision = original == null ? null : original.getRevision();
    }

    public Long getApplicationId() { return applicationId; }
    public Long getApplicantId() { return application.getApplicant().getId(); }
    public void setApplication(ApprovalApplication application) { this.application = application; }
    public String getTitle() { return application == null ? title : application.getTitle(); }
    public Long getRoomId() { return room.getId(); }
    public String getRoomName() { return roomName; }
    public LocalDateTime getStartsAt() { return startsAt; }
    public LocalDateTime getEndsAt() { return endsAt; }
    public String getLocation() { return location; }
    public String getNotes() { return notes; }
    public List<Long> getGuestIds() { return parseGuestIds(guestIds); }
    public static List<Long> parseGuestIds(String ids) {
        return ids.isEmpty() ? List.of() : Arrays.stream(ids.split(",")).map(Long::valueOf).toList();
    }
    public String getGuestNames() { return guestNames; }
    public int getSeats() { return seats; }
    public Long getOriginalEventId() { return originalEvent == null ? null : originalEvent.getId(); }
    public Long getOriginalRevision() { return originalRevision; }
    public Long getEventId() { return event == null ? null : event.getId(); }
    public void setEvent(CalendarEvent event) { this.event = event; }

    /** 用于审批列表和检索，避免把议程或线上入会链接写入通用摘要。 */
    public String summary() {
        return roomName + " · " + startsAt.toLocalDate() + " " + startsAt.toLocalTime() + " – "
                + (startsAt.toLocalDate().equals(endsAt.toLocalDate()) ? "" : endsAt.toLocalDate() + " ")
                + endsAt.toLocalTime() + " · " + seats + " 人";
    }

    /** 原会议不再由申请人维护时，也不能沿用旧改签补正。仅版本变化则可核对后重提。 */
    public String originalError(LocalDateTime now) {
        if (originalEvent == null) return null;
        if (originalEvent.isCancelled()) return "原会议已取消";
        if (!originalEvent.getOrganizer().getId().equals(getApplicantId())) return "原会议已转交";
        if (!originalEvent.getEndsAt().isAfter(now)) return "原会议已结束";
        return null;
    }

    public boolean originalChanged() {
        return originalEvent != null && !Objects.equals(originalEvent.getRevision(), originalRevision);
    }

    /** 原会议结束后改签失效，即使新时段尚未开始。 */
    public long holdDeadlineMillis() {
        var deadline = originalEvent != null && originalEvent.getEndsAt().isBefore(startsAt)
                ? originalEvent.getEndsAt() : startsAt;
        return timestamp(deadline);
    }

    public Long originalEndMillis() {
        return originalEvent == null ? null : timestamp(originalEvent.getEndsAt());
    }

    private static long timestamp(LocalDateTime time) {
        return time.atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
    }

    public String holdError(LocalDateTime now) {
        if (!application.getApplicant().isEnabled()) return "申请人已停用，时段已释放";
        String error = originalError(now);
        if (error != null) return error + "，预约时段已释放";
        if (originalChanged()) return "原会议已变更，预约时段已释放";
        return startsAt.isAfter(now) ? null : "预约时间已过，时段已释放";
    }

    public EventForm toForm() {
        var form = new EventForm();
        form.setMeeting(true);
        form.setTitle(getTitle());
        form.setRoomId(getRoomId());
        form.setStartDate(startsAt.toLocalDate());
        form.setEndDate(endsAt.toLocalDate());
        form.setStartTime(startsAt.toLocalTime().toString());
        form.setEndTime(endsAt.toLocalTime().toString());
        form.setLocation(location);
        form.setNotes(notes);
        form.setGuestIds(getGuestIds());
        form.setInviteParticipants(seats > 1);
        form.setRevision(originalRevision);
        return form;
    }
}
