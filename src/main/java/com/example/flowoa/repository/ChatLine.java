package com.example.flowoa.repository;

import java.time.LocalDateTime;

/** 聊天历史只读投影。避免按发送人加载员工、部门及负责人等实体。 */
public record ChatLine(Long id, String body, LocalDateTime sentAt, String clientId, Long senderId, String senderName) {
    static final String SELECT = "select new com.example.flowoa.repository.ChatLine("
            + "m.id, m.body, m.sentAt, m.clientId, m.sender.id, m.sender.fullName) from ";
}
