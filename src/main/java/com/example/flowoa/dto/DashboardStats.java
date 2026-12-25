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
    private long myApplications;
    private long myPending;
    private long myApproved;
    private long todoCount;
    private long unreadCount;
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

    public long getMyApplications() {
        return myApplications;
    }

    public void setMyApplications(long myApplications) {
        this.myApplications = myApplications;
    }

    public long getMyPending() {
        return myPending;
    }

    public void setMyPending(long myPending) {
        this.myPending = myPending;
    }

    public long getMyApproved() {
        return myApproved;
    }

    public void setMyApproved(long myApproved) {
        this.myApproved = myApproved;
    }

    public long getTodoCount() {
        return todoCount;
    }

    public void setTodoCount(long todoCount) {
        this.todoCount = todoCount;
    }

    public long getUnreadCount() {
        return unreadCount;
    }

    public void setUnreadCount(long unreadCount) {
        this.unreadCount = unreadCount;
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
}
