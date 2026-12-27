package com.example.flowoa.dto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;

public class EventForm {
    private UUID submissionId;
    private Long previousId;
    private Long flowRevision;
    private Long pendingChangeId;

    public Long getPendingChangeId() { return pendingChangeId; }
    public void setPendingChangeId(Long pendingChangeId) { this.pendingChangeId = pendingChangeId; }

    public UUID getSubmissionId() { return submissionId; }
    public void setSubmissionId(UUID submissionId) { this.submissionId = submissionId; }
    public Long getPreviousId() { return previousId; }
    public void setPreviousId(Long previousId) { this.previousId = previousId; }
    public Long getFlowRevision() { return flowRevision; }
    public void setFlowRevision(Long flowRevision) { this.flowRevision = flowRevision; }

    private boolean meeting;
    private boolean allDay;
    private boolean inviteParticipants;

    public boolean isInviteParticipants() { return inviteParticipants; }
    public void setInviteParticipants(boolean inviteParticipants) { this.inviteParticipants = inviteParticipants; }
    private String title;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDate;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDate;
    private String startTime;
    private String endTime;
    private Long roomId;
    private String location;
    private String notes;
    private List<Long> guestIds = new ArrayList<>();
    private Long revision;

    public boolean isMeeting() { return meeting; }
    public void setMeeting(boolean meeting) { this.meeting = meeting; }

    public boolean isAllDay() { return allDay; }
    public void setAllDay(boolean allDay) { this.allDay = allDay; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate startDate) { this.startDate = startDate; }

    public LocalDate getEndDate() { return endDate; }
    public void setEndDate(LocalDate endDate) { this.endDate = endDate; }

    public String getStartTime() { return startTime; }
    public void setStartTime(String startTime) { this.startTime = startTime; }

    public String getEndTime() { return endTime; }
    public void setEndTime(String endTime) { this.endTime = endTime; }

    public Long getRoomId() { return roomId; }
    public void setRoomId(Long roomId) { this.roomId = roomId; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public List<Long> getGuestIds() { return guestIds; }
    public void setGuestIds(List<Long> guestIds) { this.guestIds = guestIds; }

    public Long getRevision() { return revision; }
    public void setRevision(Long revision) { this.revision = revision; }
}
