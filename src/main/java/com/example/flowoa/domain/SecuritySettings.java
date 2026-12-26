package com.example.flowoa.domain;

import org.hibernate.annotations.ColumnDefault;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** 全公司共用一条策略。未配置时沿用默认值，首次变更时才写入。 */
@Entity
@Table(name = "security_settings")
public class SecuritySettings {
    public static final long COMPANY_ID = 1L;
    public static final boolean DEFAULT_CHAT_WATERMARK_ENABLED = true;

    @Id
    private Long id = COMPANY_ID;
    @Version
    private Long revision;
    @Column(nullable = false)
    @ColumnDefault("true")
    private boolean chatWatermarkEnabled = DEFAULT_CHAT_WATERMARK_ENABLED;

    public boolean isChatWatermarkEnabled() { return chatWatermarkEnabled; }

    public void setChatWatermarkEnabled(boolean enabled) {
        chatWatermarkEnabled = enabled;
    }
}
