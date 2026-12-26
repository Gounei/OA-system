package com.example.flowoa.web;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.TodoService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RequestParam;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final ApprovalService approvals;

    private final TodoService todos;

    private final NavigationCounts badges;

    public ApiController(ApprovalService approvals, TodoService todos, NavigationCounts badges) {
        this.badges = badges;
        this.todos = todos;
        this.approvals = approvals;
    }

    @GetMapping("/notifications/unread-count")
    public Map<String, Object> unreadCount(@AuthenticationPrincipal OaUserDetails user,
                                            @RequestParam(defaultValue = "false") boolean preview,
                                            @RequestParam(defaultValue = "false") boolean dashboard,
                                            @RequestParam(defaultValue = "all") String queueKind) {
        Map<String, Object> result = new HashMap<>();
        var counts = badges.forUser(user.getId());
        result.put("actor", user.getId());
        result.put("chat", counts.chat());
        result.put("unread", counts.unread());
        result.put("pending", counts.pending());
        if (preview) result.put("preview", approvals.previewIds(user.getId(), user.getRole()));
        if (dashboard) {
            var queue = todos.overview(user, DashboardController.PREVIEW_SIZE, queueKind);
            result.put("queueVersion", queue.hashCode());
            result.put("today", LocalDate.now().toString());
        }
        return result;
    }
}
