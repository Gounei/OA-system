package com.example.flowoa.dto;

import java.math.BigDecimal;
import java.util.UUID;
import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Priority;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class ApplicationForm {

    private UUID submissionId;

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
}
