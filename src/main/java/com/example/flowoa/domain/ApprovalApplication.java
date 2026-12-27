package com.example.flowoa.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "applications", indexes = {
        @jakarta.persistence.Index(name = "idx_execution_open", columnList = "execution_open,type,applicant_id"),
        @jakarta.persistence.Index(name = "idx_execution_owner", columnList = "execution_owner_id,status,type")
}, uniqueConstraints = {
        @UniqueConstraint(name = "uk_application_no", columnNames = "application_no"),
        @UniqueConstraint(name = "uk_application_submission", columnNames = { "applicant_id", "submission_id" })
})
public class ApprovalApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_no", length = 30)
    private String applicationNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ApplicationType type;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(nullable = false, length = 2000)
    private String reason;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    private LocalDate startDate;

    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Priority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ApplicationStatus status;

    @Column(nullable = false)
    private int currentStep;

    @Column(nullable = false)
    private int totalSteps;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "applicant_id", nullable = false)
    private Employee applicant;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private LocalDateTime submittedAt;

    private LocalDateTime completedAt;

    private LocalDateTime updatedAt;

    // 姓名、工号和组织信息冻结在提交时。账号关联仅用于权限与当前联系方式。
    @Column(length = 50)
    private String applicantName;
    @Column(length = 20)
    private String applicantNo;
    @Column(length = 60)
    private String applicantPosition;
    @Column(length = 80)
    private String applicantDepartment;
    private Long applicantDepartmentId;

    public void captureApplicant() {
        if (applicantName != null) return;
        applicantName = applicant.getFullName();
        applicantNo = applicant.getEmployeeNo();
        applicantPosition = applicant.getPosition();
        applicantDepartment = applicant.getDepartment().getName();
        applicantDepartmentId = applicant.getDepartment().getId();
    }

    public String getApplicantName() { return applicantName; }
    public String getApplicantNo() { return applicantNo; }
    public String getApplicantPosition() { return applicantPosition; }
    public String getApplicantDepartment() { return applicantDepartment; }
    public Long getApplicantDepartmentId() { return applicantDepartmentId; }

    @Column(name = "submission_id", length = 36, updatable = false)
    private String submissionId;

    public void setSubmissionId(String submissionId) {
        this.submissionId = submissionId;
    }

    @PrePersist
    public void onCreate() {
        captureApplicant();
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
        if (this.submittedAt == null) {
            this.submittedAt = this.createdAt;
        }
    }

    @PreUpdate
    public void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getApplicationNo() {
        return applicationNo;
    }

    public void setApplicationNo(String applicationNo) {
        this.applicationNo = applicationNo;
    }

    public ApplicationType getType() {
        return type;
    }

    public void setType(ApplicationType type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    public Priority getPriority() {
        return priority;
    }

    public void setPriority(Priority priority) {
        this.priority = priority;
    }

    public ApplicationStatus getStatus() {
        return status;
    }

    public void setStatus(ApplicationStatus status) {
        this.status = status;
    }

    public int getCurrentStep() {
        return currentStep;
    }

    public void setCurrentStep(int currentStep) {
        this.currentStep = currentStep;
    }

    public int getTotalSteps() {
        return totalSteps;
    }

    public void setTotalSteps(int totalSteps) {
        this.totalSteps = totalSteps;
    }

    public Employee getApplicant() {
        return applicant;
    }

    public void setApplicant(Employee applicant) {
        this.applicant = applicant;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getSubmittedAt() {
        return submittedAt;
    }

    public void setSubmittedAt(LocalDateTime submittedAt) {
        this.submittedAt = submittedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    @Column(columnDefinition = "LONGTEXT")
    private String businessData;

    @Column(unique = true)
    private Long previousId;

    private Long tripId;

    @Column(length = 64)
    private String fileFingerprint;

    // null 表示旧单据尚未补录，其他申请类型不参与办理队列。
    @Column(name = "execution_open")
    private Boolean executionOpen;

    // 经办人与申请人分开保存。空值兼容历史采购单，交接不能改写申请人快照。
    @Column(name = "execution_owner_id")
    private Long executionOwnerId;

    public Long getExecutionOwnerId() { return executionOwnerId; }
    public void setExecutionOwnerId(Long id) { executionOwnerId = id; }

    public void setExecutionOpen(boolean open) { executionOpen = open; }

    public String getBusinessData() { return businessData; }
    public void setBusinessData(String businessData) { this.businessData = businessData; }

    public Long getPreviousId() { return previousId; }
    public void setPreviousId(Long previousId) { this.previousId = previousId; }

    public Long getTripId() { return tripId; }
    public void setTripId(Long tripId) { this.tripId = tripId; }

    public String getFileFingerprint() { return fileFingerprint; }
    public void setFileFingerprint(String fileFingerprint) { this.fileFingerprint = fileFingerprint; }

    @Column(length = 64, unique = true)
    private String receiptNo;

    private LocalDateTime paidAt;

    @Column(length = 60)
    private String paidBy;

    public String getReceiptNo() { return receiptNo; }
    public void setReceiptNo(String receiptNo) { this.receiptNo = receiptNo; }

    public LocalDateTime getPaidAt() { return paidAt; }
    public void setPaidAt(LocalDateTime paidAt) { this.paidAt = paidAt; }

    public String getPaidBy() { return paidBy; }
    public void setPaidBy(String paidBy) { this.paidBy = paidBy; }

    @Column(length = 160)
    private String routeNote;
    private Long flowRevision;
    private LocalDateTime flowPublishedAt;
    @Column(length = 500)
    private String initialCopies;

    public String getRouteNote() { return routeNote; }
    public void setRouteNote(String routeNote) { this.routeNote = routeNote; }

    public Long getFlowRevision() { return flowRevision; }
    public void setFlowRevision(Long flowRevision) { this.flowRevision = flowRevision; }

    public LocalDateTime getFlowPublishedAt() { return flowPublishedAt; }
    public void setFlowPublishedAt(LocalDateTime flowPublishedAt) { this.flowPublishedAt = flowPublishedAt; }

    public String getInitialCopies() { return initialCopies; }
    public void setInitialCopies(String initialCopies) { this.initialCopies = initialCopies; }
}
