-- 从 6c735cf 或同等任务协作版本升级。既有会议保持原状态，无需补录申请。
-- 应用首次启动时，若缺少会议室预约流程则补建，保留已有流程配置。
CREATE TABLE IF NOT EXISTS room_bookings (
    application_id BIGINT NOT NULL,
    room_id BIGINT NOT NULL,
    room_name VARCHAR(60) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    location VARCHAR(200) NOT NULL,
    notes VARCHAR(1000) NOT NULL,
    guest_ids VARCHAR(1050) NOT NULL,
    guest_names VARCHAR(3000) NOT NULL,
    seats INT NOT NULL,
    original_event_id BIGINT,
    original_revision BIGINT,
    event_id BIGINT,
    PRIMARY KEY (application_id),
    KEY idx_booking_interval (room_id, starts_at, ends_at),
    KEY idx_booking_original (original_event_id),
    KEY idx_booking_event (event_id),
    CONSTRAINT fk_booking_application FOREIGN KEY (application_id) REFERENCES applications(id),
    CONSTRAINT fk_booking_room FOREIGN KEY (room_id) REFERENCES meeting_rooms(id),
    CONSTRAINT fk_booking_original FOREIGN KEY (original_event_id) REFERENCES calendar_events(id),
    CONSTRAINT fk_booking_event FOREIGN KEY (event_id) REFERENCES calendar_events(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会议室预约申请快照及生效日程';
