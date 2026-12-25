package com.example.flowoa.domain;

public enum NotificationType {
    APPROVAL("审批进度", "check-square"),
    TODO("待办提醒", "bell"),
    SYSTEM("系统通知", "activity");

    private final String label;
    private final String icon;

    NotificationType(String label, String icon) {
        this.label = label;
        this.icon = icon;
    }

    public String getLabel() {
        return label;
    }

    public String getIcon() {
        return icon;
    }
}
