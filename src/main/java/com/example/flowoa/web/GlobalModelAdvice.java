package com.example.flowoa.web;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestAttribute;

import com.example.flowoa.repository.DirectMessageRepository;
import com.example.flowoa.security.OaOidcUser;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.NotificationService;
import com.example.flowoa.sso.LocalSsoServices;

/**
 * 为所有登录后的页面注入当前用户、待办数量和未读消息数量。
 */
@ControllerAdvice
public class GlobalModelAdvice {

    private final NotificationService notificationService;
    private final ApprovalService approvalService;

    private final DirectMessageRepository messages;
    private final Optional<LocalSsoServices> sso;

    public GlobalModelAdvice(NotificationService notificationService, ApprovalService approvalService,
                             DirectMessageRepository messages, Optional<LocalSsoServices> sso) {
        this.sso = sso;
        this.messages = messages;
        this.notificationService = notificationService;
        this.approvalService = approvalService;
    }

    @ModelAttribute
    public void addCommonAttributes(Model model, HttpServletRequest request, @AuthenticationPrincipal OaUserDetails user,
                                    @RequestAttribute(required = false) OaUserDetails currentProfile) {
        String state = sso.map(LocalSsoServices::state).orElse("off");
        model.addAttribute("ssoEnabled", "ready".equals(state));
        model.addAttribute("ssoStarting", "starting".equals(state));
        model.addAttribute("ssoAuthenticated", "ready".equals(state) && user instanceof OaOidcUser);
        sso.ifPresent(services -> {
            if ("/login".equals(request.getServletPath())) {
                String switchAccount = request.getParameter("ssoError") != null ? "?switch=true" : "";
                model.addAttribute("ssoLoginUrl", services.oaUrl() + "/oauth2/authorization/keycloak" + switchAccount);
            }
            model.addAttribute("ssoPortalUrl", services.portalUrl());
        });
        if (user == null || request.getServletPath().startsWith("/api/chat")
                || request.getServletPath().startsWith("/api/mail/")) {
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // 仅在一级办公页面显示底部导航，编辑、详情和聊天窗口留出完整操作空间。
        model.addAttribute("mobileWorkspace", switch (path) {
            case "/dashboard", "/todos", "/calendar", "/chat", "/apps", "/tasks", "/notifications",
                 "/applications", "/contacts" -> true;
            default -> false;
        });
        model.addAttribute("noticeReader", switch (path) {
            case "/notifications", "/dashboard", "/todos", "/search" -> true;
            default -> false;
        });
        model.addAttribute("managementPage", path.matches("/(manage|employees|departments|roles|delegations|workflow|audit|admin|calendar/rooms)(/.*)?"));
        model.addAttribute("loginUser", currentProfile == null ? user : currentProfile);
        model.addAttribute("chatCount", messages.countByRecipientIdAndReadAtIsNull(user.getId()));
        model.addAttribute("unreadCount", notificationService.unreadCount(user.getId()));
        model.addAttribute("pendingApprovalCount", approvalService.pendingCount(user.getId()));
    }
}
