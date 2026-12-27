-- 从 8c75814 及使用相同任务表结构的版本升级，仅在已选定的业务库执行一次。
-- 旧任务保持原状态，review_required 为 NULL 时仍可直接完成。
ALTER TABLE work_tasks
    ADD COLUMN review_required BIT(1) NULL DEFAULT NULL AFTER status,
    DROP CHECK ck_work_state,
    ADD CONSTRAINT ck_work_task_status CHECK (status IN ('OPEN', 'DOING', 'REVIEW', 'DONE', 'CANCELLED'));

CREATE TABLE IF NOT EXISTS work_task_collaborators (
    task_id BIGINT NOT NULL,
    employee_id BIGINT NOT NULL,
    PRIMARY KEY (task_id, employee_id),
    INDEX idx_work_collaborator_employee (employee_id, task_id),
    CONSTRAINT fk_work_collaborator_task FOREIGN KEY (task_id) REFERENCES work_tasks(id),
    CONSTRAINT fk_work_collaborator_employee FOREIGN KEY (employee_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS work_subtasks (
    id BIGINT NOT NULL AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    assignee_id BIGINT NOT NULL,
    done BIT(1) NOT NULL DEFAULT b'0',
    PRIMARY KEY (id),
    INDEX idx_work_subtasks_task (task_id, id),
    INDEX idx_work_subtasks_assignee (assignee_id, task_id),
    CONSTRAINT fk_work_subtask_task FOREIGN KEY (task_id) REFERENCES work_tasks(id),
    CONSTRAINT fk_work_subtask_assignee FOREIGN KEY (assignee_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
