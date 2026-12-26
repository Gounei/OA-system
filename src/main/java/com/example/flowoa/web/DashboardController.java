package com.example.flowoa.web;

import java.time.YearMonth;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.DashboardService;

@Controller
public class DashboardController {

    private final DashboardService dashboardService;
    private final ApprovalService approvalService;

    public DashboardController(DashboardService dashboardService, ApprovalService approvalService) {
        this.dashboardService = dashboardService;
        this.approvalService = approvalService;
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal OaUserDetails user, Model model) {
        DashboardStats stats = dashboardService.stats(user, YearMonth.now());
        model.addAttribute("stats", stats);
        model.addAttribute("applicationTypes", ApplicationType.values());
        model.addAttribute("recentApplications", dashboardService.recent(user.getId()));
        boolean globalView = user.getRole().isCompanyStats();
        model.addAttribute("canViewAll", user.getRole() == Role.ADMIN || user.getRole() == Role.HR);
        model.addAttribute("globalView", globalView);

        List<ApprovalTask> pendingTasks = List.of();
        if (model.getAttribute("pendingApprovalCount") instanceof Long count && count > 0) {
            Page<ApprovalTask> pending = approvalService.pending(user.getId(), 0);
            pendingTasks = pending.getContent().stream().limit(3).toList();
        }
        model.addAttribute("pendingTasks", pendingTasks);
        return "dashboard";
    }
}
