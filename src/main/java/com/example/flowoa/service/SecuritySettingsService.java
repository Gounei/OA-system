package com.example.flowoa.service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.SecuritySettings;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.SecuritySettingsRepository;
import com.example.flowoa.security.OaUserDetails;

@Service
public class SecuritySettingsService {
    private final SecuritySettingsRepository settings;
    private final EmployeeRepository employees;
    private final AuditService audit;
    private final ApplicationEventPublisher events;

    public SecuritySettingsService(SecuritySettingsRepository settings, EmployeeRepository employees, AuditService audit, ApplicationEventPublisher events) {
        this.events = events;
        this.settings = settings;
        this.employees = employees;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public boolean chatWatermarkEnabled() {
        return settings.findById(SecuritySettings.COMPANY_ID)
                .map(SecuritySettings::isChatWatermarkEnabled).orElse(SecuritySettings.DEFAULT_CHAT_WATERMARK_ENABLED);
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public void setChatWatermarkEnabled(OaUserDetails user, boolean enabled) {
        var actor = employees.findByIdForUpdate(user.getId()).filter(user::matchesSession)
                .filter(employee -> employee.getRole() == Role.ADMIN)
                .orElseThrow(() -> new AccessDeniedException("仅系统管理员可修改安全设置"));
        var policy = settings.findById(SecuritySettings.COMPANY_ID).orElseGet(SecuritySettings::new);
        if (policy.isChatWatermarkEnabled() == enabled) return;

        policy.setChatWatermarkEnabled(enabled);
        settings.save(policy);
        events.publishEvent(ChatUpdates.Change.ALL);
        audit.record(actor, "聊天水印设置", "安全设置", null, enabled ? "开启全员聊天水印" : "关闭全员聊天水印");
    }
}
