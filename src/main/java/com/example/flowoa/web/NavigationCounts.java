package com.example.flowoa.web;

import java.time.LocalDate;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.NotificationService;

@Component
public record NavigationCounts(ChatService messages, NotificationService notifications, ApprovalService approvals) {
    public record Counts(long chat, long unread, long pending) {
        // 工作台轮询只计算一次预览。待办无变化时用 204，响应头仍可独立更新角标。
        void writeHeaders(HttpServletResponse response, Long actor, LocalDate today) {
            response.setHeader("X-Flow-Actor", actor.toString());
            response.setHeader("X-Flow-Day", today.toString());
            response.setHeader("X-Flow-Chat", Long.toString(chat));
            response.setHeader("X-Flow-Unread", Long.toString(unread));
            response.setHeader("X-Flow-Pending", Long.toString(pending));
        }
    }

    public Counts forUser(Long id) {
        return new Counts(messages.unread(id), notifications.unreadCount(id), approvals.pendingCount(id));
    }
}
