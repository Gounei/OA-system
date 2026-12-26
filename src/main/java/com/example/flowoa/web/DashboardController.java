package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.YearMonth;


import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.TodoService;
import com.example.flowoa.service.WorkspaceService;
import com.example.flowoa.service.DashboardService;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.repository.BulletinRepository;
import org.springframework.data.domain.PageRequest;
import com.example.flowoa.service.RequestDocuments;
import com.example.flowoa.service.ScheduleService;

@Controller
public class DashboardController {

    private final DashboardService dashboardService;
    private final ApplicationService applications;
    private final TodoService todos;
    private final FulfillmentService fulfillment;
    private final WorkspaceService workspace;
    static final int PREVIEW_SIZE = 4;

    private final ScheduleService schedule;
    private final BulletinRepository bulletins;
    private final RequestDocuments documents;

    public DashboardController(DashboardService dashboardService, TodoService todos,
                               FulfillmentService fulfillment, WorkspaceService workspace,
                               ScheduleService schedule, RequestDocuments documents,
                               BulletinRepository bulletins, ApplicationService applications) {
        this.applications = applications;
        this.bulletins = bulletins;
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
                .filter(e -> e.url().startsWith("/applications/new/")).toList());
        model.addAttribute("shortcuts", desktop.shortcuts(user.getRole()));
        var recent = dashboardService.recent(user.getId());
        model.addAttribute("recentApplications", recent);
        model.addAttribute("stages", applications.currentSteps(recent));
        model.addAttribute("fulfillment", fulfillment.summarize(recent));
        boolean globalView = user.getRole().isCompanyStats();
        model.addAttribute("canViewAll", user.getRole().isCompanyApplications());
        model.addAttribute("globalView", globalView);

        model.addAttribute("bulletins", bulletins.list(user.getId(), false, "all", "all", "%",
                PageRequest.of(0, 3)).getContent());
        model.addAttribute("deskQueue", todos.overview(user, PREVIEW_SIZE, queueKind));
        return "dashboard";
    }

    @GetMapping("/dashboard/queue")
    public String queue(@AuthenticationPrincipal OaUserDetails user, Model model,
                        @RequestParam(defaultValue = "all") String queueKind) {
        model.addAttribute("deskQueue", todos.overview(user, PREVIEW_SIZE, queueKind));
        return "dashboard :: queue";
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
