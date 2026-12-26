package com.example.flowoa.dto;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 各操作分别绑定允许写入的字段。账号、密码和启停状态不属于编辑表单。 */
public final class EmployeeEdit {
    private EmployeeEdit() {}

    public record Profile(
            @NotBlank(message = "请输入员工姓名") @Size(max = 50, message = "姓名最多 50 个字符") String fullName,
            @NotBlank(message = "请输入邮箱") @Email(message = "邮箱格式不正确")
            @Size(max = 100, message = "邮箱最多 100 个字符") String email,
            @Size(max = 30, message = "手机号最多 30 个字符") String phone,
            @NotNull Long revision) {
        public static Profile of(Employee employee) {
            return new Profile(employee.getFullName(), employee.getEmail(), employee.getPhone(), employee.getRevision());
        }
    }

    public record Assignment(
            @NotBlank(message = "请输入岗位") @Size(max = 60, message = "岗位最多 60 个字符") String position,
            @NotNull(message = "请选择所属部门") Long departmentId,
            @NotNull(message = "请选择系统角色") Role role,
            @NotNull Long revision) {
        public static Assignment of(Employee employee) {
            return new Assignment(employee.getPosition(), employee.getDepartment().getId(),
                    employee.getRole(), employee.getRevision());
        }
    }

    public record Handover(String calendarAction, Long successorId) {}
}
