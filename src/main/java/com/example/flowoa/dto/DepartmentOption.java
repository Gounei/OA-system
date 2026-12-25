package com.example.flowoa.dto;

/**
 * 部门下拉选项，作为 Redis 缓存值使用。
 */
public class DepartmentOption {

    private Long id;
    private String code;
    private String name;
    private String managerName;

    public DepartmentOption() {
    }

    public DepartmentOption(Long id, String code, String name, String managerName) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.managerName = managerName;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getManagerName() {
        return managerName;
    }

    public void setManagerName(String managerName) {
        this.managerName = managerName;
    }
}
