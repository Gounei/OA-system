package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

/** 发布后原文、范围与署名不可改写。勘误时撤回原文，另行发布。 */
@Entity
@Table(name = "bulletins",
        uniqueConstraints = @UniqueConstraint(name = "uk_bulletin_submission", columnNames = {"publisher_id", "submission_id"}),
        indexes = @Index(name = "ix_bulletin_publisher", columnList = "publisher_id,published_at"))
public class Bulletin {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Version
    private long revision;
    @Column(nullable = false, length = 36)
    private String submissionId;
    @Column(nullable = false, length = 12)
    private String kind;
    @Column(nullable = false, length = 120)
    private String title;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;
    @Column(nullable = false)
    private Long publisherId;
    @Column(nullable = false, length = 50)
    private String publisherName;
    @Column(nullable = false)
    private LocalDateTime publishedAt;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String audience;
    @Column(nullable = false)
    private boolean signatureRequired;
    private LocalDateTime withdrawnAt;
    @Column(length = 200)
    private String withdrawalReason;

    protected Bulletin() {}

    public Bulletin(Employee actor, String submissionId, String kind, String title, String content,
                    String audience, boolean signatureRequired) {
        publisherId = actor.getId();
        publisherName = actor.getFullName();
        publishedAt = LocalDateTime.now();
        this.submissionId = submissionId;
        this.kind = kind;
        this.title = title;
        this.content = content;
        this.audience = audience;
        this.signatureRequired = signatureRequired;
    }

    public void withdraw(String reason) {
        withdrawnAt = LocalDateTime.now();
        withdrawalReason = reason;
    }

    public Long getId() { return id; }
    public long getRevision() { return revision; }
    public String getKind() { return kind; }
    public String getLabel() { return "NOTICE".equals(kind) ? "公告" : "制度"; }
    public String getTitle() { return title; }
    public String getContent() { return content; }
    public Long getPublisherId() { return publisherId; }
    public String getPublisherName() { return publisherName; }
    public LocalDateTime getPublishedAt() { return publishedAt; }
    public String getAudience() { return audience; }
    public boolean isSignatureRequired() { return signatureRequired; }
    public LocalDateTime getWithdrawnAt() { return withdrawnAt; }
    public String getWithdrawalReason() { return withdrawalReason; }
}
