package com.example.flowoa.web;

import java.util.Map;

import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {

    // 与页面使用 GlobalModelAdvice 中同一次读取的个人计数。
    @GetMapping("/notifications/unread-count")
    public Map<String, Object> unreadCount(Model model) {
        return Map.of("unread", model.getAttribute("unreadCount"),
                "pending", model.getAttribute("pendingApprovalCount"));
    }
}
