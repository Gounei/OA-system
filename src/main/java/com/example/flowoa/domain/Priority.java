package com.example.flowoa.domain;

public enum Priority {
    NORMAL("普通", "badge badge-gray"),
    URGENT("加急", "badge badge-amber");

    private final String label;
    private final String badgeClass;

    Priority(String label, String badgeClass) {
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
