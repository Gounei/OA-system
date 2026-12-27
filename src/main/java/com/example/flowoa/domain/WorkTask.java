package com.example.flowoa.domain;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.persistence.*;

@Entity
@Table(name = "work_tasks", uniqueConstraints =
        @UniqueConstraint(name = "uk_work_request", columnNames = {"creator_id", "client_id"}), indexes = {
        @Index(columnList = "assignee_id,status,due_at"),
        @Index(columnList = "creator_id,status,due_at"),
        @Index(columnList = "supervisor_id,status,due_at"),
        @Index(columnList = "meeting_id") })
public class WorkTask {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    private long revision;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Employee creator;
    // 创建人为历史事实，也是幂等键的一部分。交接仅改变当前的管理、验收职责。
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supervisor_id")
    private Employee supervisor;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Employee assignee;
    @Column(length = 36, nullable = false, updatable = false)
    private String clientId;
    @Column(length = 120, nullable = false)
    private String title;
    @Column(length = 2000, nullable = false)
    private String details;
    @Column(nullable = false)
    private LocalDateTime dueAt;
    @Column(nullable = false)
    private LocalDateTime createdAt;
    @Column(nullable = false)
    private LocalDateTime updatedAt;
    @Column(length = 12, nullable = false)
    private String status;
    // 旧任务没有验收配置。允许空列，兼容已有文件库的增量升级。
    @Column(name = "review_required")
    private Boolean reviewRequired;
    @ManyToMany
    @JoinTable(name = "work_task_collaborators",
            joinColumns = @JoinColumn(name = "task_id"),
            inverseJoinColumns = @JoinColumn(name = "employee_id"),
            indexes = @Index(columnList = "employee_id,task_id"))
    private Set<Employee> collaborators = new LinkedHashSet<>();
    private Long meetingId;
    private Long messageId;
    private Long applicationId;

    public Long getId() { return id; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }

    public Employee getCreator() { return creator; }
    public void setCreator(Employee creator) { this.creator = creator; }

    public Employee getSupervisor() { return supervisor == null ? creator : supervisor; }
    public void setSupervisor(Employee supervisor) { this.supervisor = supervisor; }

    public Employee getAssignee() { return assignee; }
    public void setAssignee(Employee assignee) { this.assignee = assignee; }

    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }

    public LocalDateTime getDueAt() { return dueAt; }
    public void setDueAt(LocalDateTime dueAt) { this.dueAt = dueAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Long getMeetingId() { return meetingId; }
    public void setMeetingId(Long meetingId) { this.meetingId = meetingId; }

    public Long getMessageId() { return messageId; }
    public void setMessageId(Long messageId) { this.messageId = messageId; }

    public Long getApplicationId() { return applicationId; }
    public void setApplicationId(Long applicationId) { this.applicationId = applicationId; }

    public boolean isReviewRequired() { return Boolean.TRUE.equals(reviewRequired); }
    public void setReviewRequired(boolean reviewRequired) { this.reviewRequired = reviewRequired; }
    public Set<Employee> getCollaborators() { return collaborators; }
    public boolean isReview() { return "REVIEW".equals(status); }
    public boolean isEditable() { return "OPEN".equals(status) || "DOING".equals(status); }
    public boolean isActive() { return isEditable() || isReview(); }
    public boolean isOverdue() { return isActive() && dueAt.isBefore(LocalDateTime.now()); }
    public String getStatusLabel() { return label(status); }
    public static String label(String status) {
        return switch (status) {
            case "OPEN" -> "待开始";
            case "DOING" -> "进行中";
            case "REVIEW" -> "待验收";
            case "DONE" -> "已完成";
            case "CANCELLED" -> "已取消";
            default -> throw new IllegalStateException(status);
        };
    }
}
