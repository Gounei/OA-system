package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.DashboardService;
import com.example.flowoa.service.RequestDocuments;
import com.example.flowoa.service.ScheduleService;

@Controller
public class DashboardController {

    private final DashboardService dashboardService;
    private final ApprovalService approvalService;

    private final ScheduleService schedule;
    private final RequestDocuments documents;

    public DashboardController(DashboardService dashboardService, ApprovalService approvalService,
                               ScheduleService schedule, RequestDocuments documents) {
        this.schedule = schedule;
        this.documents = documents;
        this.dashboardService = dashboardService;
        this.approvalService = approvalService;
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal OaUserDetails user, Model model) {
        DashboardStats stats = dashboardService.stats(user, YearMonth.now());
        model.addAttribute("stats", stats);
        LocalDate today = LocalDate.now();
        model.addAttribute("today", today);
        var week = schedule.days(user.getId(), today, 7);
        model.addAttribute("days", week);
        model.addAttribute("upcoming", week.stream().flatMap(d -> d.events().stream()).distinct()
                .filter(e -> e.end().isAfter(java.time.LocalDateTime.now())).limit(3).toList());
        model.addAttribute("drafts", documents.list(user.getId(), 0));
        model.addAttribute("corrections", dashboardService.corrections(user.getId()));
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

    @GetMapping("/calendar")
    public String calendar(@AuthenticationPrincipal OaUserDetails user,
                           @RequestParam(required = false) LocalDate date, Model model) {
        LocalDate today = LocalDate.now();
        LocalDate selected = date == null ? today : date;
        if (selected.getYear() < 1001 || selected.getYear() > 9998) return "redirect:/calendar";
        LocalDate first = selected.withDayOfMonth(1);
        int offset = first.getDayOfWeek().getValue() - 1;
        int size = ((offset + selected.lengthOfMonth() + 6) / 7) * 7;
        var days = schedule.days(user.getId(), first.minusDays(offset), size);
        model.addAttribute("today", today);
        model.addAttribute("selected", selected);
        model.addAttribute("days", days);
        model.addAttribute("pendingInvites", schedule.pendingInvites(user.getId()));
        model.addAttribute("chosen", days.get(offset + selected.getDayOfMonth() - 1));
        return "calendar";
    }

    @GetMapping("/api/calendar/check")
    @ResponseBody
    public boolean overlap(@AuthenticationPrincipal OaUserDetails user,
                           @RequestParam LocalDate start, @RequestParam LocalDate end) {
        long count = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        if (count <= 0 || count > 365 || start.getYear() < 1000 || end.getYear() > 9999) return false;
        return schedule.overlap(user.getId(), start, end);
    }
}
