package com.example.flowoa.dto;

import com.example.flowoa.domain.Role;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class EmployeeForm {

    @NotBlank(message = "请输入登录账号")
    @Pattern(regexp = "[A-Za-z0-9_.-]{3,30}", message = "账号需为 3-30 位字母、数字、点、下划线或短横线")
    private String username;

    @NotBlank(message = "请输入员工姓名")
    @Size(max = 50, message = "姓名长度不能超过 50 个字符")
    private String fullName;

    @NotBlank(message = "请输入邮箱")
    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过 100 个字符")
    private String email;

    @Size(max = 30, message = "手机号长度不能超过 30 个字符")
    private String phone;

    @NotBlank(message = "请输入岗位")
    @Size(max = 60, message = "岗位长度不能超过 60 个字符")
    private String position;

    @NotNull(message = "请选择系统角色")
    private Role role = Role.EMPLOYEE;

    @NotNull(message = "请选择所属部门")
    private Long departmentId;

    private boolean enabled = true;

    private String password;

    private String confirmPassword;

    private Boolean expectedEnabled;
    private String calendarAction;
    private Long successorId;

    public Boolean getExpectedEnabled() { return expectedEnabled; }
    public void setExpectedEnabled(Boolean expectedEnabled) { this.expectedEnabled = expectedEnabled; }
    public String getCalendarAction() { return calendarAction; }
    public void setCalendarAction(String calendarAction) { this.calendarAction = calendarAction; }

    public Long getSuccessorId() { return successorId; }
    public void setSuccessorId(Long successorId) { this.successorId = successorId; }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getPosition() {
        return position;
    }

    public void setPosition(String position) {
        this.position = position;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }
}
