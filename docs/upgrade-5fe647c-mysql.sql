-- 供 5fe647c 版本的 MySQL 业务库升级，仅新增四张表。请先备份并选择目标库。
-- 正式环境请由管理员在会议室管理中录入真实资源。
CREATE TABLE IF NOT EXISTS meeting_rooms (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(60) NOT NULL,
    capacity INT NOT NULL,
    enabled BIT(1) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_room_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会议室资源';

CREATE TABLE IF NOT EXISTS calendar_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    revision BIGINT NOT NULL,
    organizer_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    all_day BIT(1) NOT NULL,
    meeting BIT(1) NOT NULL,
    cancelled BIT(1) NOT NULL,
    room_id BIGINT,
    location VARCHAR(200),
    notes VARCHAR(1000),
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_organizer_start (organizer_id, starts_at),
    KEY idx_room_interval (room_id, starts_at, ends_at),
    CONSTRAINT fk_event_employee FOREIGN KEY (organizer_id) REFERENCES employees(id),
    CONSTRAINT fk_event_room FOREIGN KEY (room_id) REFERENCES meeting_rooms(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '个人日程与会议';

CREATE TABLE IF NOT EXISTS meeting_invites (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    employee_id BIGINT NOT NULL,
    response VARCHAR(12) NOT NULL,
    responded_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_meeting_attendee (event_id, employee_id),
    KEY idx_invite_response (employee_id, response),
    CONSTRAINT fk_invite_event FOREIGN KEY (event_id) REFERENCES calendar_events(id),
    CONSTRAINT fk_invite_employee FOREIGN KEY (employee_id) REFERENCES employees(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '个人邀请与参会回执';

CREATE TABLE IF NOT EXISTS partner_contacts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    revision BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    department_id BIGINT,
    direction VARCHAR(12) NOT NULL,
    visibility VARCHAR(12) NOT NULL,
    company VARCHAR(100) NOT NULL,
    name VARCHAR(50) NOT NULL,
    position VARCHAR(60),
    phone VARCHAR(30),
    email VARCHAR(120),
    notes VARCHAR(300),
    archived BIT(1) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_partner_group (direction, archived, company),
    CONSTRAINT fk_partner_owner FOREIGN KEY (owner_id) REFERENCES employees(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '上下游企业联系人';
