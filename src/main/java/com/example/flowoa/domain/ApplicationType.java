package com.example.flowoa.domain;

public enum ApplicationType {
    LEAVE("请假申请", "休假、事假、年假等申请", "calendar"),
    EXPENSE("费用报销", "差旅、招待、办公等费用报销", "wallet"),
    TRIP("出差申请", "外出拜访、驻场与差旅备案", "briefcase"),
    PROCUREMENT("采购申请", "物资、服务与设备采购", "cart"),
    SEAL("用印申请", "合同章、公章等用印审批", "stamp");

    private final String label;
    private final String description;
    private final String icon;

    ApplicationType(String label, String description, String icon) {
        this.label = label;
        this.description = description;
        this.icon = icon;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public String getIcon() {
        return icon;
    }

    public String getSlug() {
        return switch (this) {
            case LEAVE -> "leave";
            case EXPENSE -> "expense";
            case TRIP -> "trip";
            case PROCUREMENT -> "procurement";
            case SEAL -> "seal";
        };
    }

    public boolean requiresAmount() {
        return this == EXPENSE || this == PROCUREMENT;
    }

    public int getMaxDays() {
        return switch (this) {
            case LEAVE -> 365;
            case TRIP -> 180;
            default -> 0;
        };
    }

    public boolean requiresPeriod() {
        return this == LEAVE || this == TRIP;
    }

    public String getConditionLabel() {
        if (requiresAmount()) return "申请金额（元）";
        return requiresPeriod() ? "申请天数（自然日）" : "用印份数";
    }

    public String getConditionUnit() {
        return requiresAmount() ? "元" : requiresPeriod() ? "天" : "份";
    }
}
