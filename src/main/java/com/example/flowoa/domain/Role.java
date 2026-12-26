package com.example.flowoa.domain;

public enum Role {
    ADMIN("系统管理员", "拥有系统配置与全局数据权限"),
    HR("人事专员", "负责员工档案与人事类审批"),
    MANAGER("部门经理", "负责部门申请的一级审批"),
    FINANCE("财务专员", "负责费用与采购类审批"),
    EMPLOYEE("普通员工", "提交申请并查看本人事项");

    private final String label;
    private final String description;

    Role(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public boolean isCompanyStats() {
        return this == ADMIN || this == HR || this == FINANCE;
    }

    public boolean isAdmin() {
        return this == ADMIN;
    }
}
