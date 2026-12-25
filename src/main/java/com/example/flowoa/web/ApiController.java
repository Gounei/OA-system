package com.example.flowoa.web;

import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.NotificationService;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final NotificationService notificationService;

    public ApiController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping("/notifications/unread-count")
    public Map<String, Object> unreadCount(@AuthenticationPrincipal OaUserDetails user) {
        return Map.of("unread", notificationService.unreadCount(user.getId()));
    }
}
