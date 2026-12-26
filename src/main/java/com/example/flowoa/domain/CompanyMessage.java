package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "company_messages", uniqueConstraints =
        @UniqueConstraint(name = "uk_company_chat_request", columnNames = {"sender_id", "client_id"}),
        indexes = @Index(name = "idx_company_chat_sent", columnList = "sent_at,id"))
public class CompanyMessage {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Employee sender;

    @Column(length = 36, nullable = false)
    private String clientId;

    @Column(length = 2000, nullable = false)
    private String body;

    @Column(nullable = false)
    private LocalDateTime sentAt;

    protected CompanyMessage() {}

    public CompanyMessage(Employee sender, String clientId, String body, LocalDateTime sentAt) {
        this.sender = sender;
        this.clientId = clientId;
        this.body = body;
        this.sentAt = sentAt;
    }

    public Long getId() { return id; }
    public Employee getSender() { return sender; }
    public String getClientId() { return clientId; }
    public String getBody() { return body; }
    public LocalDateTime getSentAt() { return sentAt; }
}
