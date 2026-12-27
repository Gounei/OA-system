package com.example.flowoa.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.multipart.MultipartFile;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Priority;
import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class ApplicationForm {

    private UUID submissionId;

    // 由会议室预约快照计算，通用申请表单不能指定该人数。
    @JsonIgnore
    private int roomSeats;

    public int getRoomSeats() { return roomSeats; }
    public void setRoomSeats(int roomSeats) { this.roomSeats = roomSeats; }

    public UUID getSubmissionId() {
        return submissionId;
    }

    public void setSubmissionId(UUID submissionId) {
        this.submissionId = submissionId;
    }

    @NotNull(message = "请选择申请类型")
    private ApplicationType type = ApplicationType.LEAVE;

    @NotBlank(message = "请输入申请标题")
    @Size(min = 2, max = 120, message = "标题长度需在 2-120 个字符之间")
    private String title;

    @NotBlank(message = "请填写申请事由")
    @Size(min = 5, max = 2000, message = "申请事由需在 5-2000 个字符之间")
    private String reason;

    @DecimalMin(value = "0.01", message = "金额必须大于 0")
    @Digits(integer = 10, fraction = 2, message = "金额最多保留两位小数")
    private BigDecimal amount;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDate;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDate;

    @NotNull(message = "请选择紧急程度")
    private Priority priority = Priority.NORMAL;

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

    private BusinessDetail details = new BusinessDetail();
    private Long previousId;
    private Long tripId;
    private long draftVersion;

    public BusinessDetail getDetails() { return details; }
    public void setDetails(BusinessDetail details) { this.details = details; }

    public Long getPreviousId() { return previousId; }
    public void setPreviousId(Long previousId) { this.previousId = previousId; }

    public Long getTripId() { return tripId; }
    public void setTripId(Long tripId) { this.tripId = tripId; }

    public long getDraftVersion() { return draftVersion; }
    public void setDraftVersion(long draftVersion) { this.draftVersion = draftVersion; }

    @JsonIgnore
    private List<MultipartFile> files = List.of();
    @JsonIgnore
    private List<Long> removed = List.of();

    public List<MultipartFile> getFiles() { return files; }
    public void setFiles(List<MultipartFile> files) { this.files = files; }

    public List<Long> getRemoved() { return removed; }
    public void setRemoved(List<Long> removed) { this.removed = removed; }

    private Long flowRevision;
    private List<Long> ccIds = new ArrayList<>();

    public Long getFlowRevision() { return flowRevision; }
    public void setFlowRevision(Long flowRevision) { this.flowRevision = flowRevision; }

    public List<Long> getCcIds() { return ccIds; }
    public void setCcIds(List<Long> ccIds) { this.ccIds = ccIds; }
}
