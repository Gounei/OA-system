package com.example.flowoa.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "application_files", indexes = { @Index(columnList = "application_id"), @Index(columnList = "owner_id,draft_key") })
public class ApplicationFile {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long ownerId;
    private Long applicationId;
    @Column(length = 36)
    private String draftKey;
    @Column(nullable = false, length = 140)
    private String filename;
    @Lob @Column(nullable = false, columnDefinition = "LONGBLOB")
    private byte[] content;
    private int byteSize;
    @Column(length = 64, nullable = false)
    private String digest;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }

    public Long getApplicationId() { return applicationId; }
    public void setApplicationId(Long applicationId) { this.applicationId = applicationId; }

    public String getDraftKey() { return draftKey; }
    public void setDraftKey(String draftKey) { this.draftKey = draftKey; }

    public String getFilename() { return filename; }
    public void setFilename(String filename) { this.filename = filename; }

    public byte[] getContent() { return content; }
    public void setContent(byte[] content) { this.content = content; }

    public int getByteSize() { return byteSize; }
    public void setByteSize(int byteSize) { this.byteSize = byteSize; }

    public String getDigest() { return digest; }
    public void setDigest(String digest) { this.digest = digest; }
}
