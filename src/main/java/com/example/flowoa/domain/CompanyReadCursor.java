package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "company_read_cursors", indexes =
        @Index(name = "idx_company_cursor_message", columnList = "message_id"))
public class CompanyReadCursor {
    @Id
    private Long employeeId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "employee_id")
    private Employee employee;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private CompanyMessage message;

    @Column(nullable = false)
    private LocalDateTime messageAt;

    @Column(nullable = false)
    private LocalDateTime readAt;

    protected CompanyReadCursor() {}

    public CompanyReadCursor(Employee employee) {
        this.employee = employee;
    }

    // 已读进度取群消息的服务端时间，实际阅读时间只做记录。多端回执迟到也不能让进度倒退。
    public void advance(CompanyMessage target, LocalDateTime now) {
        var time = target.getSentAt();
        if (message != null && (time.isBefore(messageAt)
                || (time.equals(messageAt) && target.getId() <= message.getId()))) return;
        message = target;
        messageAt = time;
        var observed = now.isBefore(time) ? time : now;
        if (readAt == null || observed.isAfter(readAt)) readAt = observed;
    }

    public long getMessageId() { return message.getId(); }
    public LocalDateTime getMessageAt() { return messageAt; }
    public LocalDateTime getReadAt() { return readAt; }
}
