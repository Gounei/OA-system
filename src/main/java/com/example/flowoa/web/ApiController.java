package com.example.flowoa.web;

import java.util.Map;
import java.util.HashMap;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.TodoService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RequestParam;

import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final ApprovalService approvals;

    private final TodoService todos;

    public ApiController(ApprovalService approvals, TodoService todos) {
        this.todos = todos;
        this.approvals = approvals;
    }

    // 与页面使用 GlobalModelAdvice 中同一次读取的个人计数。
    @GetMapping("/notifications/unread-count")
    public Map<String, Object> unreadCount(Model model, @AuthenticationPrincipal OaUserDetails user,
                                            @RequestParam(defaultValue = "false") boolean preview,
                                            @RequestParam(defaultValue = "false") boolean dashboard) {
        Map<String, Object> result = new HashMap<>();
        result.put("chat", model.getAttribute("chatCount"));
        result.put("unread", model.getAttribute("unreadCount"));
        result.put("pending", model.getAttribute("pendingApprovalCount"));
        if (preview) result.put("preview", approvals.previewIds(user.getId(), user.getRole()));
        if (dashboard) {
            var queue = todos.overview(user, DashboardController.PREVIEW_SIZE);
            result.put("queueVersion", queue.hashCode());
        }
        return result;
    }
}
