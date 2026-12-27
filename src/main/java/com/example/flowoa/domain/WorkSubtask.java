package com.example.flowoa.domain;

import jakarta.persistence.*;

/** 子任务只属于一个主任务。可见范围、截止时间和版本锁均由主任务管理。 */
@Entity
@Table(name = "work_subtasks", indexes = {
        @Index(columnList = "task_id,id"), @Index(columnList = "assignee_id,task_id") })
public class WorkSubtask {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private WorkTask task;
    @Column(nullable = false, length = 120)
    private String title;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Employee assignee;
    @Column(nullable = false)
    private boolean done;

    protected WorkSubtask() {}

    public WorkSubtask(WorkTask task, String title, Employee assignee) {
        this.task = task;
        this.title = title;
        this.assignee = assignee;
    }

    public Long getId() { return id; }
    public WorkTask getTask() { return task; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Employee getAssignee() { return assignee; }
    public void setAssignee(Employee assignee) { this.assignee = assignee; }
    public boolean isDone() { return done; }
    public void setDone(boolean done) { this.done = done; }
}
