-- 从 1a058ce 升级。保留原有一对一消息及已读时间。首条群消息自动创建全员群的发送时间记录。
CREATE TABLE IF NOT EXISTS company_chat_rooms (
    code VARCHAR(16) NOT NULL PRIMARY KEY,
    last_sent_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS company_messages (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    sender_id BIGINT NOT NULL,
    client_id VARCHAR(36) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    sent_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_company_chat_request (sender_id, client_id),
    KEY idx_company_chat_sent (sent_at, id),
    CONSTRAINT fk_company_sender FOREIGN KEY (sender_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS company_read_cursors (
    employee_id BIGINT NOT NULL PRIMARY KEY,
    message_id BIGINT NOT NULL,
    message_at DATETIME(6) NOT NULL,
    read_at DATETIME(6) NOT NULL,
    KEY idx_company_cursor_message (message_id),
    CONSTRAINT fk_company_cursor_employee FOREIGN KEY (employee_id) REFERENCES employees(id),
    CONSTRAINT fk_company_cursor_message FOREIGN KEY (message_id) REFERENCES company_messages(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
