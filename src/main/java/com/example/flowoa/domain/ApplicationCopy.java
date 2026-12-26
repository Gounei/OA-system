package com.example.flowoa.domain;

import java.time.LocalDateTime;
import jakarta.persistence.*;

@Entity
@Table(name = "application_copies", uniqueConstraints = @UniqueConstraint(columnNames = {"application_id", "recipient_id"}),
       indexes = @Index(columnList = "recipient_id,read_at,created_at"))
public class ApplicationCopy {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    @JoinColumn(name = "application_id")
    private ApprovalApplication application;
    @Column(nullable = false)
    private Long recipientId;
    @Column(length = 60, nullable = false)
    private String recipientName;
    private Long senderId;
    @Column(length = 60, nullable = false)
    private String senderName;
    private LocalDateTime createdAt;
    private LocalDateTime readAt;

    protected ApplicationCopy() {}

    public ApplicationCopy(ApprovalApplication app, Employee sender, Employee recipient) {
        application = app;
        senderId = sender.getId();
        senderName = sender.getFullName();
        recipientId = recipient.getId();
        recipientName = recipient.getFullName();
        createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public ApprovalApplication getApplication() { return application; }
    public Long getRecipientId() { return recipientId; }
    public String getRecipientName() { return recipientName; }
    public String getSenderName() { return senderName; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getReadAt() { return readAt; }
    public void acknowledge() { if (readAt == null) readAt = LocalDateTime.now(); }
}
