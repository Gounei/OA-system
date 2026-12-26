package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "work_task_logs", indexes = @Index(columnList = "task_id,id"))
public class WorkTaskLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private WorkTask task;
    @Column(nullable = false, length = 50)
    private String actorName;
    @Column(nullable = false, length = 20)
    private String action;
    @Column(nullable = false, length = 1000)
    private String note;
    @Column(nullable = false)
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public WorkTask getTask() { return task; }
    public void setTask(WorkTask task) { this.task = task; }

    public String getActorName() { return actorName; }
    public void setActorName(String actorName) { this.actorName = actorName; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

}
