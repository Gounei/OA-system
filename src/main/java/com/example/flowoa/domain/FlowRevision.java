package com.example.flowoa.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import jakarta.persistence.*;

@Entity
@Table(name = "flow_revisions", uniqueConstraints = @UniqueConstraint(columnNames = {"flow_id", "revision"}))
public class FlowRevision {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long flowId;
    private long revision;
    @Column(length = 100)
    private String name;
    @Column(length = 300)
    private String description;
    private boolean enabled;
    @Column(precision = 12, scale = 2)
    private BigDecimal thresholdValue;
    @Column(length = 1000)
    private String stepsText;
    @Column(length = 60)
    private String publisher;
    private LocalDateTime publishedAt;

    protected FlowRevision() {}

    public FlowRevision(ApprovalFlow flow, String stepsText, String publisher) {
        this.flowId = flow.getId();
        this.revision = flow.getRevision();
        this.name = flow.getName();
        this.description = flow.getDescription();
        this.enabled = flow.isEnabled();
        this.thresholdValue = flow.getThresholdValue();
        this.stepsText = stepsText;
        this.publisher = publisher;
        this.publishedAt = flow.getUpdatedAt();
    }

    public long getRevision() { return revision; }
    public String getName() { return name; }
    public String getPublisher() { return publisher; }
    public LocalDateTime getPublishedAt() { return publishedAt; }
    public String getStepsText() { return stepsText; }
    public BigDecimal getThresholdValue() { return thresholdValue; }
    public boolean isEnabled() { return enabled; }
}
