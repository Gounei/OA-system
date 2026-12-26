package com.example.flowoa.domain;

public enum TaskStatus {
    WAITING("未开始", "badge badge-gray"),
    PENDING("待审批", "badge badge-blue"),
    APPROVED("已通过", "badge badge-green"),
    RETURNED("待补正", "badge badge-amber"),
    REJECTED("已驳回", "badge badge-red"),
    CANCELLED("已取消", "badge badge-gray");

    private final String label;
    private final String badgeClass;

    TaskStatus(String label, String badgeClass) {
        this.label = label;
        this.badgeClass = badgeClass;
    }

    public String getLabel() {
        return label;
    }

    public String getBadgeClass() {
        return badgeClass;
    }
}
