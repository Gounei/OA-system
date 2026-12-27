-- 自 76e8d75 升级。先停机并备份，按 docs/DEVELOPMENT.md 顺序执行一次。
-- 历史采购单默认仍由原申请人收货，已有任务默认仍由创建人管理。
ALTER TABLE applications
    ADD COLUMN execution_owner_id BIGINT NULL AFTER execution_open,
    ADD INDEX idx_execution_owner (execution_owner_id, status, type),
    ADD CONSTRAINT fk_execution_owner FOREIGN KEY (execution_owner_id) REFERENCES employees(id);

ALTER TABLE work_tasks
    ADD COLUMN supervisor_id BIGINT NULL AFTER creator_id,
    ADD INDEX ix_supervised_work (supervisor_id, status, due_at),
    ADD CONSTRAINT fk_work_supervisor FOREIGN KEY (supervisor_id) REFERENCES employees(id);
