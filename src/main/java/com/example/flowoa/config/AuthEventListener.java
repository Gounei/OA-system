package com.example.flowoa.config;

import java.time.LocalDateTime;

import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaOidcUser;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.AuditService;

/**
 * 登录成功后记录最后登录时间，并写入审计日志。
 */
@Component
public class AuthEventListener {

    private final EmployeeRepository employeeRepository;
    private final AuditService auditService;

    public AuthEventListener(EmployeeRepository employeeRepository, AuditService auditService) {
        this.employeeRepository = employeeRepository;
        this.auditService = auditService;
    }

    @EventListener
    @Transactional
    public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
        if (!(event.getAuthentication().getPrincipal() instanceof OaUserDetails principal)) {
            return;
        }
        employeeRepository.findById(principal.getId()).ifPresent(employee -> {
            employee.setLastLoginAt(LocalDateTime.now());
            employeeRepository.save(employee);
            auditService.record(employee, "登录", "会话", employee.getId(),
                    principal instanceof OaOidcUser ? "通过统一身份认证登录" : "用户登录系统");
        });
    }
}
