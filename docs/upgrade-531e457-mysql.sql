-- 仅供 531e457 存量业务库升级，停服、备份后在选定数据库执行一次。
-- 旧申请保留原内容，不推测节点激活时间、历史票号或付款结果。
ALTER TABLE applications
    ADD COLUMN `business_data` LONGTEXT NULL,
    ADD COLUMN `previous_id` BIGINT NULL,
    ADD COLUMN `trip_id` BIGINT NULL,
    ADD COLUMN `file_fingerprint` VARCHAR(64) NULL,
    ADD COLUMN `receipt_no` VARCHAR(64) NULL,
    ADD COLUMN `paid_at` DATETIME(6) NULL,
    ADD COLUMN `paid_by` VARCHAR(60) NULL,
    ADD UNIQUE KEY uk_application_previous (previous_id),
    ADD UNIQUE KEY uk_application_receipt (receipt_no),
    ADD KEY idx_agenda (applicant_id, start_date, end_date),
    ADD KEY idx_trip (trip_id),
    ADD KEY idx_payments (type, status, paid_at),
    ADD CONSTRAINT fk_application_previous FOREIGN KEY (previous_id) REFERENCES applications(id),
    ADD CONSTRAINT fk_application_trip FOREIGN KEY (trip_id) REFERENCES applications(id);

ALTER TABLE approval_tasks
    ADD COLUMN activated_at DATETIME(6) NULL COMMENT '实际进入待办的时间，历史值未知时为空',
    ADD COLUMN reminded_at DATETIME(6) NULL;

CREATE TABLE IF NOT EXISTS application_drafts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    owner_id BIGINT NOT NULL,
    draft_key VARCHAR(36) NOT NULL,
    title VARCHAR(120) NULL,
    payload LONGTEXT NOT NULL,
    type VARCHAR(30) NOT NULL,
    saved_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_draft_owner (owner_id, draft_key),
    CONSTRAINT fk_draft_owner FOREIGN KEY (owner_id) REFERENCES employees(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '私人申请草稿';

CREATE TABLE IF NOT EXISTS application_files (
    id BIGINT NOT NULL AUTO_INCREMENT,
    owner_id BIGINT NOT NULL,
    application_id BIGINT NULL,
    draft_key VARCHAR(36) NULL,
    filename VARCHAR(140) NOT NULL,
    byte_size INT NOT NULL,
    digest VARCHAR(64) NOT NULL,
    content LONGBLOB NOT NULL,
    PRIMARY KEY (id),
    KEY idx_file_application (application_id),
    KEY idx_file_draft (owner_id, draft_key),
    CONSTRAINT fk_file_owner FOREIGN KEY (owner_id) REFERENCES employees(id),
    CONSTRAINT fk_file_app FOREIGN KEY (application_id) REFERENCES applications(id),
    CONSTRAINT chk_file_scope CHECK ((application_id IS NULL) <> (draft_key IS NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '草稿与正式申请材料';

CREATE TABLE IF NOT EXISTS invoice_claims (
    id BIGINT NOT NULL AUTO_INCREMENT,
    application_id BIGINT NOT NULL,
    invoice_no VARCHAR(48) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_invoice (invoice_no),
    CONSTRAINT fk_claim_app FOREIGN KEY (application_id) REFERENCES applications(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '在审和已批报销占用的票号';

CREATE TABLE IF NOT EXISTS execution_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    application_id BIGINT NOT NULL,
    line_index INT NOT NULL,
    reference_no VARCHAR(64) NOT NULL,
    quantity INT NOT NULL,
    actor_id BIGINT NOT NULL,
    actor_name VARCHAR(60) NOT NULL,
    recorded_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_execution_batch (application_id, line_index, reference_no),
    CONSTRAINT fk_execution_app FOREIGN KEY (application_id) REFERENCES applications(id),
    CONSTRAINT fk_execution_actor FOREIGN KEY (actor_id) REFERENCES employees(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '逐行收货和用印批次';
