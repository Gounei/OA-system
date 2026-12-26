-- 仅既有 9680743 版本 MySQL 数据库升级时执行一次。停写备份后执行，再启动新应用分批补齐来源。
ALTER TABLE notifications
    ADD COLUMN source_type VARCHAR(24) NULL,
    ADD COLUMN source_id BIGINT NULL,
    ADD COLUMN approval_task_id BIGINT NULL,
    ADD INDEX idx_notice_source (source_type, source_id, approval_task_id);
ALTER TABLE meeting_rooms ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;
ALTER TABLE applications
    ADD COLUMN execution_open BIT(1) NULL,
    ADD INDEX idx_execution_open (execution_open, type, applicant_id);
