package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "direct_messages", uniqueConstraints =
        @UniqueConstraint(name = "uk_chat_request", columnNames = {"sender_id", "client_id"}), indexes = {
        @Index(columnList = "sender_id,recipient_id,id"),
        @Index(columnList = "recipient_id,read_at,sender_id,id")})
public class DirectMessage {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Employee sender;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Employee recipient;
    @Column(length = 36, nullable = false)
    private String clientId;
    @Column(length = 2000, nullable = false)
    private String body;
    @Column(nullable = false)
    private LocalDateTime sentAt;
    private LocalDateTime readAt;

    public Long getId() { return id; }
    public Employee getSender() { return sender; }
    public void setSender(Employee sender) { this.sender = sender; }

    public Employee getRecipient() { return recipient; }
    public void setRecipient(Employee recipient) { this.recipient = recipient; }

    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }

    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }

    public LocalDateTime getSentAt() { return sentAt; }
    public void setSentAt(LocalDateTime sentAt) { this.sentAt = sentAt; }

    public LocalDateTime getReadAt() { return readAt; }
    public void setReadAt(LocalDateTime readAt) { this.readAt = readAt; }

}
