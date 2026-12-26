package com.example.flowoa.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.NotificationService;

/**
 * 为所有登录后的页面注入当前用户、待办数量和未读消息数量。
 */
@ControllerAdvice
public class GlobalModelAdvice {

    private final NotificationService notificationService;
    private final ApprovalService approvalService;

    public GlobalModelAdvice(NotificationService notificationService, ApprovalService approvalService) {
        this.notificationService = notificationService;
        this.approvalService = approvalService;
    }

    @ModelAttribute
    public void addCommonAttributes(Model model, @AuthenticationPrincipal OaUserDetails user,
                                    @RequestAttribute(required = false) OaUserDetails currentProfile) {
        if (user == null) {
            return;
        }
        model.addAttribute("loginUser", currentProfile == null ? user : currentProfile);
        model.addAttribute("unreadCount", notificationService.unreadCount(user.getId()));
        model.addAttribute("pendingApprovalCount", approvalService.pendingCount(user.getId()));
    }
}
