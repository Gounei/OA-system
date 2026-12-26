package com.example.flowoa.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "calendar_events", indexes = {
        @Index(columnList = "organizer_id,starts_at"), @Index(columnList = "room_id,starts_at,ends_at")})
public class CalendarEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    private long revision;
    private LocalDateTime updatedAt;
    @ManyToOne(optional = false)
    private Employee organizer;
    @Column(length = 100, nullable = false)
    private String title;
    @Column(nullable = false)
    private LocalDateTime startsAt;
    @Column(nullable = false)
    private LocalDateTime endsAt;
    private boolean allDay;
    private boolean meeting;
    private boolean cancelled;
    @ManyToOne
    private MeetingRoom room;
    @Column(length = 200)
    private String location;
    @Column(length = 1000)
    private String notes;

    public Long getId() { return id; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }

    public Employee getOrganizer() { return organizer; }
    public void setOrganizer(Employee organizer) { this.organizer = organizer; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public LocalDateTime getStartsAt() { return startsAt; }
    public void setStartsAt(LocalDateTime startsAt) { this.startsAt = startsAt; }

    public LocalDateTime getEndsAt() { return endsAt; }
    public void setEndsAt(LocalDateTime endsAt) { this.endsAt = endsAt; }

    public boolean isAllDay() { return allDay; }
    public void setAllDay(boolean allDay) { this.allDay = allDay; }

    public boolean isMeeting() { return meeting; }
    public void setMeeting(boolean meeting) { this.meeting = meeting; }

    public boolean isCancelled() { return cancelled; }
    public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }

    public MeetingRoom getRoom() { return room; }
    public void setRoom(MeetingRoom room) { this.room = room; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public LocalDate getLastDay() { return endsAt.minusNanos(1).toLocalDate(); }

    public String getVenue() { return room == null ? location : room.getName(); }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
