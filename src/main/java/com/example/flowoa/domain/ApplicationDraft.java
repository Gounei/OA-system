package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "application_drafts", uniqueConstraints = @UniqueConstraint(columnNames = {"owner_id", "draft_key"}))
public class ApplicationDraft {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long ownerId;
    @Column(nullable = false, length = 36)
    private String draftKey;
    @Column(length = 120)
    private String title;
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String payload;
    @Enumerated(EnumType.STRING) @Column(length = 30, nullable = false)
    private ApplicationType type;
    @Column(nullable = false)
    private LocalDateTime savedAt;
    @Version
    private Long version;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }

    public String getDraftKey() { return draftKey; }
    public void setDraftKey(String draftKey) { this.draftKey = draftKey; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }

    public ApplicationType getType() { return type; }
    public void setType(ApplicationType type) { this.type = type; }

    public LocalDateTime getSavedAt() { return savedAt; }
    public void setSavedAt(LocalDateTime savedAt) { this.savedAt = savedAt; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
