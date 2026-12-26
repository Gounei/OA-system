-- 从 36c1cfe 升级。已部署过安全设置的实例保留原有策略。
-- 全局安全策略。未配置时默认开启聊天水印，管理员首次关闭时写入。
CREATE TABLE IF NOT EXISTS security_settings (
    id BIGINT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    chat_watermark_enabled BIT(1) NOT NULL DEFAULT b'1',
    PRIMARY KEY (id),
    CONSTRAINT ck_security_settings_company CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '全局安全设置';

-- 同步早期安全设置表的列默认值，不修改已保存的开关。
ALTER TABLE security_settings ALTER COLUMN chat_watermark_enabled SET DEFAULT b'1';
