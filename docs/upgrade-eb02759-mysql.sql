-- 从 eb02759 升级。先备份，选择现有 FlowOA 库后执行。仅新增表。
-- 任务及进展。来源通过独立业务记录校验，正文不会自动复制进任务。
CREATE TABLE IF NOT EXISTS work_tasks (
    id BIGINT NOT NULL AUTO_INCREMENT,
    revision BIGINT NOT NULL DEFAULT 0,
    creator_id BIGINT NOT NULL,
    assignee_id BIGINT NOT NULL,
    client_id VARCHAR(36) NOT NULL,
    title VARCHAR(120) NOT NULL,
    details VARCHAR(2000) NOT NULL,
    due_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    status VARCHAR(12) NOT NULL,
    meeting_id BIGINT,
    message_id BIGINT,
    application_id BIGINT,
    PRIMARY KEY (id),
    UNIQUE KEY uk_work_request (creator_id, client_id),
    INDEX ix_assigned_work (assignee_id, status, due_at),
    INDEX ix_created_work (creator_id, status, due_at),
    INDEX ix_meeting_work (meeting_id),
    CONSTRAINT fk_work_creator FOREIGN KEY (creator_id) REFERENCES employees(id),
    CONSTRAINT fk_work_owner FOREIGN KEY (assignee_id) REFERENCES employees(id),
    CONSTRAINT ck_work_state CHECK (status IN ('OPEN', 'DOING', 'DONE', 'CANCELLED')),
    CONSTRAINT ck_work_origin CHECK ((meeting_id IS NOT NULL) + (message_id IS NOT NULL) +
                                      (application_id IS NOT NULL) <= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS work_task_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    actor_name VARCHAR(50) NOT NULL,
    action VARCHAR(20) NOT NULL,
    note VARCHAR(1000) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    INDEX ix_work_history (task_id, id),
    CONSTRAINT fk_work_history FOREIGN KEY (task_id) REFERENCES work_tasks(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS meeting_minutes (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    edition INT NOT NULL,
    edit_version BIGINT NOT NULL,
    published BIT(1) NOT NULL,
    author_id BIGINT NOT NULL,
    author_name VARCHAR(50) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    body TEXT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_minutes_event_edition (event_id, edition),
    KEY idx_minutes_publications (event_id, published, edition),
    CONSTRAINT fk_minutes_event FOREIGN KEY (event_id) REFERENCES calendar_events(id),
    CONSTRAINT fk_minutes_author FOREIGN KEY (author_id) REFERENCES employees(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会议纪要草稿与发布版本';

-- 公告与制度。发布人和接收人信息按发布时的组织关系留存。
CREATE TABLE IF NOT EXISTS bulletins (
    id BIGINT NOT NULL AUTO_INCREMENT,
    revision BIGINT NOT NULL DEFAULT 0,
    submission_id VARCHAR(36) NOT NULL,
    kind VARCHAR(12) NOT NULL,
    title VARCHAR(120) NOT NULL,
    content TEXT NOT NULL,
    publisher_id BIGINT NOT NULL,
    publisher_name VARCHAR(50) NOT NULL,
    published_at DATETIME(6) NOT NULL,
    audience TEXT NOT NULL,
    signature_required BIT(1) NOT NULL,
    withdrawn_at DATETIME(6),
    withdrawal_reason VARCHAR(200),
    PRIMARY KEY (id),
    UNIQUE KEY uk_bulletin_submission (publisher_id, submission_id),
    KEY ix_bulletin_publisher (publisher_id, published_at),
    CONSTRAINT ck_bulletin_kind CHECK (kind IN ('NOTICE', 'POLICY'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bulletin_recipients (
    id BIGINT NOT NULL AUTO_INCREMENT,
    bulletin_id BIGINT NOT NULL,
    employee_id BIGINT NOT NULL,
    employee_name VARCHAR(50) NOT NULL,
    employee_no VARCHAR(20),
    department_name VARCHAR(80) NOT NULL,
    read_at DATETIME(6),
    signed_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_bulletin_recipient (bulletin_id, employee_id),
    KEY ix_bulletin_inbox (employee_id, signed_at, bulletin_id),
    CONSTRAINT fk_recipient_bulletin FOREIGN KEY (bulletin_id) REFERENCES bulletins(id),
    CONSTRAINT ck_bulletin_read CHECK (signed_at IS NULL OR read_at IS NOT NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
