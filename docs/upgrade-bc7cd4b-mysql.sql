-- 仅供 bc7cd4b 存量库升级。停服并备份，在目标库执行一次。
-- 既有流程按固定、单人审批解释。旧单据不补造流程版本与抄送记录。
ALTER TABLE approval_flows
    ADD COLUMN threshold_value DECIMAL(12,2) NULL,
    ADD COLUMN revision BIGINT NULL;

ALTER TABLE approval_flow_steps
    ADD COLUMN route VARCHAR(10) NULL,
    ADD COLUMN joint_review BIT(1) NULL;

ALTER TABLE applications
    ADD COLUMN route_note VARCHAR(160) NULL,
    ADD COLUMN flow_revision BIGINT NULL,
    ADD COLUMN flow_published_at DATETIME(6) NULL,
    ADD COLUMN initial_copies VARCHAR(500) NULL;

ALTER TABLE approval_tasks
    ADD COLUMN joint_review BIT(1) NULL,
    ADD COLUMN add_position VARCHAR(10) NULL,
    ADD COLUMN requested_by VARCHAR(60) NULL,
    ADD COLUMN add_reason VARCHAR(300) NULL;

CREATE TABLE IF NOT EXISTS flow_revisions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    flow_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(300),
    enabled BIT(1) NOT NULL,
    threshold_value DECIMAL(12,2),
    steps_text VARCHAR(1000) NOT NULL,
    publisher VARCHAR(60),
    published_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_workflow_revision (flow_id, revision),
    CONSTRAINT fk_revision_flow FOREIGN KEY (flow_id) REFERENCES approval_flows(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批模板发布历史';

CREATE TABLE IF NOT EXISTS application_copies (
    id BIGINT NOT NULL AUTO_INCREMENT,
    application_id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    recipient_name VARCHAR(60) NOT NULL,
    sender_id BIGINT NOT NULL,
    sender_name VARCHAR(60) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_copy_recipient (application_id, recipient_id),
    KEY idx_copy_inbox (recipient_id, read_at, created_at),
    CONSTRAINT fk_copy_app FOREIGN KEY (application_id) REFERENCES applications(id),
    CONSTRAINT fk_copy_sender FOREIGN KEY (sender_id) REFERENCES employees(id),
    CONSTRAINT fk_copy_recipient FOREIGN KEY (recipient_id) REFERENCES employees(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '抄送送达与阅读记录';
