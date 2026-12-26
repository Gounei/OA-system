-- 从 b3bb1ce 升级。日程邀请沿用原有会议回执表。
CREATE TABLE IF NOT EXISTS direct_messages (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    sender_id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    client_id VARCHAR(36) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    sent_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    UNIQUE KEY uk_chat_request (sender_id, client_id),
    KEY idx_chat_pair (sender_id, recipient_id, id),
    KEY idx_chat_unread (recipient_id, read_at, sender_id, id),
    CONSTRAINT fk_chat_sender FOREIGN KEY (sender_id) REFERENCES employees(id),
    CONSTRAINT fk_chat_recipient FOREIGN KEY (recipient_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
