-- 仅用于 53c837f 版本的存量 MySQL 库。停止应用、备份并选中业务库后执行一次。
-- MySQL DDL 会自动提交。若已由 Hibernate 更新或曾部分执行，请先对照表结构。
ALTER TABLE departments
    ADD COLUMN delegate_id BIGINT NULL,
    ADD CONSTRAINT fk_department_delegate FOREIGN KEY (delegate_id) REFERENCES employees(id) ON DELETE SET NULL;

ALTER TABLE employees
    ADD COLUMN session_version VARCHAR(36) NULL,
    ADD COLUMN password_change_required BIT(1) NULL;

ALTER TABLE applications
    ADD COLUMN submission_id VARCHAR(36) NULL,
    ADD COLUMN applicant_name VARCHAR(50) NULL,
    ADD COLUMN applicant_no VARCHAR(20) NULL,
    ADD COLUMN applicant_position VARCHAR(60) NULL,
    ADD COLUMN applicant_department VARCHAR(80) NULL,
    ADD COLUMN applicant_department_id BIGINT NULL,
    ADD UNIQUE KEY uk_application_submission (applicant_id, submission_id);

-- 保留原有账号、单据与审批任务。首次启动时按升级时档案补录原单据的申请人信息。
-- 切换前请在部门管理中指定负责人和代理经理。系统不会自动授予其他部门的经理代审权限。
