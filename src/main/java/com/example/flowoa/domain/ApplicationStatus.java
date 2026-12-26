package com.example.flowoa.domain;

public enum ApplicationStatus {
    PENDING("审批中", "badge badge-blue"),
    APPROVED("已通过", "badge badge-green"),
    RETURNED("已退回", "badge badge-amber"),
    REJECTED("已驳回", "badge badge-red"),
    WITHDRAWN("已撤回", "badge badge-gray");

    private final String label;
    private final String badgeClass;

    ApplicationStatus(String label, String badgeClass) {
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
