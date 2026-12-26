package com.example.flowoa.web;

import org.springframework.stereotype.Component;

import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.NotificationService;

@Component
public record NavigationCounts(ChatService messages, NotificationService notifications, ApprovalService approvals) {
    public record Counts(long chat, long unread, long pending) {}

    public Counts forUser(Long id) {
        return new Counts(messages.unread(id), notifications.unreadCount(id), approvals.pendingCount(id));
    }
}
