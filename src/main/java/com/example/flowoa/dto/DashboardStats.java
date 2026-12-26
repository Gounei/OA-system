package com.example.flowoa.dto;

import java.math.BigDecimal;

/**
 * 看板统计数据。仅包含基础类型，可直接写入 Redis JSON 缓存。
 */
public class DashboardStats {

    private long totalEmployees;
    private long activeEmployees;
    private long totalDepartments;
    private long totalApplications;
    private long pendingApplications;
    private long approvedApplications;
    private long rejectedApplications;
    private long withdrawnApplications;
    private long monthlyNew;
    private long monthlyApproved;
    private BigDecimal monthlyApprovedAmount = BigDecimal.ZERO;
    private int pendingPercent;
    private int approvedPercent;
    private int rejectedPercent;
    private int withdrawnPercent;

    public long getTotalEmployees() {
        return totalEmployees;
    }

    public void setTotalEmployees(long totalEmployees) {
        this.totalEmployees = totalEmployees;
    }

    public long getActiveEmployees() {
        return activeEmployees;
    }

    public void setActiveEmployees(long activeEmployees) {
        this.activeEmployees = activeEmployees;
    }

    public long getTotalDepartments() {
        return totalDepartments;
    }

    public void setTotalDepartments(long totalDepartments) {
        this.totalDepartments = totalDepartments;
    }

    public long getTotalApplications() {
        return totalApplications;
    }

    public void setTotalApplications(long totalApplications) {
        this.totalApplications = totalApplications;
    }

    public long getPendingApplications() {
        return pendingApplications;
    }

    public void setPendingApplications(long pendingApplications) {
        this.pendingApplications = pendingApplications;
    }

    public long getApprovedApplications() {
        return approvedApplications;
    }

    public void setApprovedApplications(long approvedApplications) {
        this.approvedApplications = approvedApplications;
    }

    public long getRejectedApplications() {
        return rejectedApplications;
    }

    public void setRejectedApplications(long rejectedApplications) {
        this.rejectedApplications = rejectedApplications;
    }

    public long getWithdrawnApplications() {
        return withdrawnApplications;
    }

    public void setWithdrawnApplications(long withdrawnApplications) {
        this.withdrawnApplications = withdrawnApplications;
    }

    public long getMonthlyNew() {
        return monthlyNew;
    }

    public void setMonthlyNew(long monthlyNew) {
        this.monthlyNew = monthlyNew;
    }

    public long getMonthlyApproved() {
        return monthlyApproved;
    }

    public void setMonthlyApproved(long monthlyApproved) {
        this.monthlyApproved = monthlyApproved;
    }

    public BigDecimal getMonthlyApprovedAmount() {
        return monthlyApprovedAmount;
    }

    public void setMonthlyApprovedAmount(BigDecimal monthlyApprovedAmount) {
        this.monthlyApprovedAmount = monthlyApprovedAmount;
    }

    public int getPendingPercent() {
        return pendingPercent;
    }

    public void setPendingPercent(int pendingPercent) {
        this.pendingPercent = pendingPercent;
    }

    public int getApprovedPercent() {
        return approvedPercent;
    }

    public void setApprovedPercent(int approvedPercent) {
        this.approvedPercent = approvedPercent;
    }

    public int getRejectedPercent() {
        return rejectedPercent;
    }

    public void setRejectedPercent(int rejectedPercent) {
        this.rejectedPercent = rejectedPercent;
    }

    public int getWithdrawnPercent() {
        return withdrawnPercent;
    }

    public void setWithdrawnPercent(int withdrawnPercent) {
        this.withdrawnPercent = withdrawnPercent;
    }

    private long returnedApplications;
    private int returnedPercent;

    public long getReturnedApplications() { return returnedApplications; }
    public void setReturnedApplications(long returnedApplications) { this.returnedApplications = returnedApplications; }

    public int getReturnedPercent() { return returnedPercent; }
    public void setReturnedPercent(int returnedPercent) { this.returnedPercent = returnedPercent; }
}
