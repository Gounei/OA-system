package com.example.flowoa.web;

import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.example.flowoa.security.OaUserDetails;

/** 在视图确定后才装配导航。下载、接口、重定向和局部视图均不触发全局计数。 */
@Component
public class PageLayout implements WebMvcConfigurer, HandlerInterceptor {
    private static final Set<String> MOBILE = Set.of("dashboard", "todos", "calendar", "chat", "apps",
            "tasks/list", "notifications/list", "applications/list", "contacts/list");
    private static final Set<String> READERS = Set.of("notifications/list", "dashboard", "todos", "search");
    private static final Set<String> MANAGEMENT = Set.of("manage", "employees", "departments", "roles",
            "delegations", "workflow", "audit", "cache", "admin");

    private final NavigationCounts badges;

    public PageLayout(NavigationCounts badges) {
        this.badges = badges;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler, ModelAndView mav) {
        if (mav == null || mav.getViewName() == null || !(mav.getModel().get("loginUser") instanceof OaUserDetails user)) return;
        String view = mav.getViewName();
        if (view.contains(":") || view.startsWith("error/") || view.equals("login") || view.equals("approvals/preview")) return;
        String section = view.split("/", 2)[0];
        mav.addObject("pageKey", view);
        mav.addObject("pageSection", section);
        boolean thread = "chat".equals(view) && !request.getRequestURI().equals(request.getContextPath() + "/chat");
        mav.addObject("mobileWorkspace", MOBILE.contains(view) && !thread);
        mav.addObject("noticeReader", READERS.contains(view));
        mav.addObject("managementPage", MANAGEMENT.contains(section) || view.equals("calendar/rooms"));
        var counts = badges.forUser(user.getId());
        mav.addObject("chatCount", counts.chat());
        mav.addObject("unreadCount", counts.unread());
        mav.addObject("pendingApprovalCount", counts.pending());
    }
}
