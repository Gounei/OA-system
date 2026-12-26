package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 固定全员群的最后发送时间。写入时仅锁定此群，不依赖某个管理员账号。 */
@Entity
@Table(name = "company_chat_rooms")
public class CompanyChatRoom {
    @Id
    @Column(length = 16)
    private String code;

    @Column(nullable = false)
    private LocalDateTime lastSentAt;
}
