package com.example.flowoa.security;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;

/**
 * 登录会话中保存的用户信息，避免每个页面重复查询用户与角色。
 */
public class OaUserDetails implements UserDetails, CredentialsContainer, Serializable {

    private static final long serialVersionUID = 1L;

    private final Long id;
    private final String username;
    private transient String password;
    private final String sessionVersion;
    private final String fullName;
    private final String employeeNo;
    private final Role role;
    private final String departmentName;
    private final boolean enabled;

    public OaUserDetails(Employee employee) {
        this.id = employee.getId();
        this.username = employee.getUsername();
        this.password = employee.getPasswordHash();
        this.fullName = employee.getFullName();
        this.employeeNo = employee.getEmployeeNo();
        this.role = employee.getRole();
        this.departmentName = employee.getDepartment().getName();
        this.enabled = employee.isEnabled();
        this.sessionVersion = employee.getSessionVersion();
    }

    public boolean matchesSession(Employee employee) {
        return employee.isEnabled() && employee.getRole() == role
                && java.util.Objects.equals(sessionVersion, employee.getSessionVersion());
    }

    @Override
    public void eraseCredentials() { password = null; }

    public Long getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    public String getWatermarkLabel() {
        // 为工号保留空间。旧档案没有工号时用内部编号，不暴露登录名或联系方式。
        String name = fullName.codePointCount(0, fullName.length()) > 8
                ? fullName.substring(0, fullName.offsetByCodePoints(0, 8)) + "…" : fullName;
        return name + " · " + (employeeNo == null || employeeNo.isBlank() ? "ID " + id : employeeNo);
    }

    public Role getRole() {
        return role;
    }

    public String getRoleLabel() {
        return role.getLabel();
    }

    public String getDepartmentName() {
        return departmentName;
    }

    public String getInitials() {
        if (fullName == null || fullName.isBlank()) {
            return "U";
        }
        return fullName.trim().substring(0, 1);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
