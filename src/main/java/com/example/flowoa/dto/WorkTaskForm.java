package com.example.flowoa.dto;

import java.util.List;

public class WorkTaskForm {
    public static final int MAX_COLLABORATORS = 20;
    private String clientId;
    private String title;
    private String details;
    private Long assigneeId;
    private String dueDate;
    private String dueTime;
    private Long meetingId;
    private Long messageId;
    private Long applicationId;
    private List<Long> collaboratorIds = List.of();
    private boolean reviewRequired;
    private Long subtaskId;
    private Long subtaskAssigneeId;
    private String subtaskTitle;

    public List<Long> getCollaboratorIds() { return collaboratorIds; }
    public void setCollaboratorIds(List<Long> ids) { this.collaboratorIds = ids == null ? List.of() : ids; }

    public boolean isReviewRequired() { return reviewRequired; }
    public void setReviewRequired(boolean reviewRequired) { this.reviewRequired = reviewRequired; }

    public Long getSubtaskId() { return subtaskId; }
    public void setSubtaskId(Long subtaskId) { this.subtaskId = subtaskId; }

    public Long getSubtaskAssigneeId() { return subtaskAssigneeId; }
    public void setSubtaskAssigneeId(Long subtaskAssigneeId) { this.subtaskAssigneeId = subtaskAssigneeId; }

    public String getSubtaskTitle() { return subtaskTitle; }
    public void setSubtaskTitle(String subtaskTitle) { this.subtaskTitle = subtaskTitle; }

    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }

    public Long getAssigneeId() { return assigneeId; }
    public void setAssigneeId(Long assigneeId) { this.assigneeId = assigneeId; }

    public String getDueDate() { return dueDate; }
    public void setDueDate(String dueDate) { this.dueDate = dueDate; }

    public String getDueTime() { return dueTime; }
    public void setDueTime(String dueTime) { this.dueTime = dueTime; }

    public Long getMeetingId() { return meetingId; }
    public void setMeetingId(Long meetingId) { this.meetingId = meetingId; }

    public Long getMessageId() { return messageId; }
    public void setMessageId(Long messageId) { this.messageId = messageId; }

    public Long getApplicationId() { return applicationId; }
    public void setApplicationId(Long applicationId) { this.applicationId = applicationId; }

}
