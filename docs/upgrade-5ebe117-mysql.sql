-- 从 5ebe117 升级。备份并选择现有 FlowOA 库后执行，仅新增表，重复执行保留已生效的策略。
-- 全局安全策略。空表表示默认关闭，首次启用时写入。
CREATE TABLE IF NOT EXISTS security_settings (
    id BIGINT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    chat_watermark_enabled BIT(1) NOT NULL DEFAULT b'0',
    PRIMARY KEY (id),
    CONSTRAINT ck_security_settings_company CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '全局安全设置';
