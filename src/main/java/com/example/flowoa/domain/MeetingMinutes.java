package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

/** 每次发布冻结一版。最后一版尚未发布时，仅组织者本人能继续编辑自己的草稿。 */
@Entity
@Table(name = "meeting_minutes",
        uniqueConstraints = @UniqueConstraint(name = "uk_minutes_event_edition", columnNames = {"event_id", "edition"}),
        indexes = @Index(name = "idx_minutes_publications", columnList = "event_id,published,edition"))
public class MeetingMinutes {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private CalendarEvent event;

    @Column(nullable = false)
    private int edition;
    @Column(nullable = false)
    private long editVersion;
    @Column(nullable = false)
    private boolean published;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    private Employee author;
    @Column(length = 50, nullable = false)
    private String authorName;
    @Column(nullable = false)
    private LocalDateTime updatedAt;
    @Column(columnDefinition = "TEXT", nullable = false)
    private String body;

    protected MeetingMinutes() {}

    public MeetingMinutes(CalendarEvent event, int edition, long previousEditVersion) {
        this.event = event;
        this.edition = edition;
        this.editVersion = previousEditVersion;
    }

    public void write(Employee writer, String text, boolean publish) {
        if (published) throw new IllegalStateException("已发布的会议纪要不可覆盖");
        author = writer;
        authorName = writer.getFullName();
        body = text;
        updatedAt = LocalDateTime.now();
        published = publish;
        editVersion++;
    }

    public int getEdition() { return edition; }
    public long getEditVersion() { return editVersion; }
    public boolean isPublished() { return published; }
    public Employee getAuthor() { return author; }
    public String getAuthorName() { return authorName; }
    public String getBody() { return body; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
