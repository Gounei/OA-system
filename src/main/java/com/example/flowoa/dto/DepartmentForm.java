package com.example.flowoa.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class DepartmentForm {

    @NotBlank(message = "请输入部门编码")
    @Pattern(regexp = "[A-Za-z0-9_-]{2,30}", message = "部门编码需为 2-30 位字母、数字、下划线或短横线")
    private String code;

    @NotBlank(message = "请输入部门名称")
    @Size(max = 80, message = "部门名称长度不能超过 80 个字符")
    private String name;

    private Long parentId;
    private Long revision;

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public Long getRevision() { return revision; }
    public void setRevision(Long revision) { this.revision = revision; }

    private Long delegateId;

    public Long getDelegateId() { return delegateId; }
    public void setDelegateId(Long delegateId) { this.delegateId = delegateId; }

    private Long managerId;

    @Size(max = 300, message = "部门简介长度不能超过 300 个字符")
    private String description;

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

    public Long getManagerId() {
        return managerId;
    }

    public void setManagerId(Long managerId) {
        this.managerId = managerId;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
