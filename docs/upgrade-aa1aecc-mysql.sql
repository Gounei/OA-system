-- 旧部门保留原 ID、归属和审批关系。parent_id 为空表示一级部门。
ALTER TABLE departments
    ADD COLUMN parent_id BIGINT NULL COMMENT '上级部门',
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0 COMMENT '部门编辑版本',
    ADD INDEX idx_department_parent (parent_id),
    ADD CONSTRAINT fk_department_parent FOREIGN KEY (parent_id) REFERENCES departments (id) ON DELETE RESTRICT;

-- 审批代理按原部门和两位经理保存快照，部门归档不删除授权历史。
CREATE TABLE IF NOT EXISTS approval_delegations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    department_id BIGINT NOT NULL,
    department_name VARCHAR(80) NOT NULL,
    manager_id BIGINT NOT NULL,
    manager_name VARCHAR(50) NOT NULL,
    delegate_id BIGINT NOT NULL,
    delegate_name VARCHAR(50) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    reason VARCHAR(200),
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(50) NOT NULL,
    revoked_at DATETIME(6),
    revoked_by VARCHAR(50),
    PRIMARY KEY (id),
    INDEX ix_delegation_window (department_id, revoked_at, ends_at, starts_at),
    INDEX ix_delegation_manager (manager_id, revoked_at),
    INDEX ix_delegation_delegate (delegate_id, revoked_at),
    CONSTRAINT ck_delegation_interval CHECK (ends_at > starts_at),
    CONSTRAINT ck_delegation_managers CHECK (manager_id <> delegate_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
