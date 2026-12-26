package com.example.flowoa.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class BulletinForm {
    private UUID submissionId;
    private String kind = "NOTICE";
    private String title;
    private String content;
    private String scope = "selected";
    private List<String> departments = new ArrayList<>();
    private boolean signatureRequired;

    public UUID getSubmissionId() { return submissionId; }
    public void setSubmissionId(UUID submissionId) { this.submissionId = submissionId; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public List<String> getDepartments() { return departments; }
    public void setDepartments(List<String> departments) { this.departments = departments; }
    public boolean isSignatureRequired() { return signatureRequired; }
    public void setSignatureRequired(boolean signatureRequired) { this.signatureRequired = signatureRequired; }
}
