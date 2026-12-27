package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.TodoService;
import com.example.flowoa.service.WorkspaceService;
import com.example.flowoa.service.DashboardService;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.RequestDocuments;
import com.example.flowoa.service.ScheduleService;

@Controller
public class DashboardController {

    private final DashboardService dashboardService;
    private final NavigationCounts badges;
    private final ApplicationService applications;
    private final TodoService todos;
    private final FulfillmentService fulfillment;
    private final WorkspaceService workspace;
    static final int PREVIEW_SIZE = 4;
    // 快速发起保留五个常用入口，其他申请统一从「全部类型」进入。
    private static final Set<String> QUICK_APPLICATIONS = Set.of(
            "/applications/new/leave", "/applications/new/expense", "/applications/new/trip",
            "/applications/new/procurement", "/applications/new/seal");

    private final ScheduleService schedule;
    private final RequestDocuments documents;

    public DashboardController(DashboardService dashboardService, TodoService todos,
                               FulfillmentService fulfillment, WorkspaceService workspace,
                               ScheduleService schedule, RequestDocuments documents,
                               ApplicationService applications, NavigationCounts badges) {
        this.badges = badges;
        this.applications = applications;
        this.schedule = schedule;
        this.documents = documents;
        this.dashboardService = dashboardService;
        this.todos = todos;
        this.fulfillment = fulfillment;
        this.workspace = workspace;
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal OaUserDetails user, Model model,
                            @RequestParam(defaultValue = "all") String queueKind) {
        DashboardStats stats = dashboardService.stats(user, YearMonth.now());
        model.addAttribute("stats", stats);
        LocalDate today = LocalDate.now();
        model.addAttribute("today", today);
        var week = schedule.days(user.getId(), today, 7);
        model.addAttribute("days", week);
        model.addAttribute("upcoming", week.stream().flatMap(d -> d.events().stream()).distinct()
                .filter(e -> e.end().isAfter(java.time.LocalDateTime.now())).limit(3).toList());
        model.addAttribute("drafts", documents.list(user.getId(), 0));
        var desktop = workspace.desktop(user);
        model.addAttribute("quickApps", desktop.entries().stream()
                .filter(e -> QUICK_APPLICATIONS.contains(e.url())).toList());
        model.addAttribute("shortcuts", desktop.shortcuts(user.getRole()));
        var recent = dashboardService.recent(user.getId());
        model.addAttribute("recentApplications", recent);
        model.addAttribute("stages", applications.currentSteps(recent));
        model.addAttribute("fulfillment", fulfillment.summarize(recent));
        boolean globalView = user.getRole().isCompanyStats();
        model.addAttribute("canViewAll", user.getRole().isCompanyApplications());
        model.addAttribute("globalView", globalView);

        model.addAttribute("deskQueue", todos.overview(user, PREVIEW_SIZE, queueKind));
        return "dashboard";
    }

    @GetMapping("/dashboard/queue")
    public String queue(@AuthenticationPrincipal OaUserDetails user, Model model,
                        @RequestParam(defaultValue = "all") String queueKind,
                        @RequestParam(required = false) Integer version, HttpServletResponse response) {
        var queue = todos.overview(user, PREVIEW_SIZE, queueKind);
        if (version != null) {
            badges.forUser(user.getId()).writeHeaders(response, user.getId(), LocalDate.now());
            if (version == queue.hashCode()) {
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                return null;
            }
        }
        model.addAttribute("deskQueue", queue);
        return "dashboard :: queue";
    }
}
