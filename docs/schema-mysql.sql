-- FlowOA 企业员工 OA 审批管理系统 · MySQL 8.x 建表脚本
-- 默认开发环境使用 H2 文件数据库，无需执行本脚本；切换到 mysql profile 时可先执行本文件。
-- 首次启动时应用会自动初始化部门、员工、流程模板和示例申请数据。

CREATE DATABASE IF NOT EXISTS `flowoa`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE `flowoa`;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS `audit_logs`;
DROP TABLE IF EXISTS `notifications`;
DROP TABLE IF EXISTS `approval_tasks`;
DROP TABLE IF EXISTS `applications`;
DROP TABLE IF EXISTS `approval_flow_steps`;
DROP TABLE IF EXISTS `approval_flows`;
DROP TABLE IF EXISTS `employees`;
DROP TABLE IF EXISTS `departments`;

SET FOREIGN_KEY_CHECKS = 1;

-- ---------------------------------------------------------------------------
-- 1. 部门表
-- ---------------------------------------------------------------------------
CREATE TABLE `departments` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code` VARCHAR(30) NOT NULL COMMENT '部门编码',
    `name` VARCHAR(80) NOT NULL COMMENT '部门名称',
    `description` VARCHAR(300) NULL COMMENT '部门简介',
    `delegate_id` BIGINT NULL COMMENT '指定代理经理',
    `manager_id` BIGINT NULL COMMENT '部门负责人（员工 ID）',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `updated_at` DATETIME(6) NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_department_code` (`code`),
    UNIQUE KEY `uk_department_name` (`name`),
    KEY `idx_department_manager` (`manager_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '部门';

-- ---------------------------------------------------------------------------
-- 2. 员工表（同时承担登录账号与角色权限）
-- ---------------------------------------------------------------------------
CREATE TABLE `employees` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `employee_no` VARCHAR(20) NULL COMMENT '员工编号，如 EMP0001',
    `username` VARCHAR(40) NOT NULL COMMENT '登录账号',
    `session_version` VARCHAR(36) NULL,
    `password_change_required` BIT(1) NULL,
    `password_hash` VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码哈希',
    `full_name` VARCHAR(50) NOT NULL COMMENT '姓名',
    `email` VARCHAR(100) NOT NULL COMMENT '邮箱',
    `phone` VARCHAR(30) NULL COMMENT '手机号',
    `position` VARCHAR(60) NULL COMMENT '岗位',
    `role` VARCHAR(20) NOT NULL COMMENT '角色：ADMIN/HR/MANAGER/FINANCE/EMPLOYEE',
    `department_id` BIGINT NOT NULL COMMENT '所属部门',
    `enabled` BIT(1) NOT NULL DEFAULT b'1' COMMENT '账号是否启用',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `last_login_at` DATETIME(6) NULL COMMENT '最近登录时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_employee_username` (`username`),
    UNIQUE KEY `uk_employee_email` (`email`),
    UNIQUE KEY `uk_employee_no` (`employee_no`),
    KEY `idx_employee_department` (`department_id`),
    KEY `idx_employee_role_enabled` (`role`, `enabled`),
    CONSTRAINT `fk_employee_department` FOREIGN KEY (`department_id`) REFERENCES `departments` (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '员工账号';

ALTER TABLE `departments`
    ADD CONSTRAINT `fk_department_delegate`
        FOREIGN KEY (`delegate_id`) REFERENCES `employees` (`id`) ON DELETE SET NULL,
    ADD CONSTRAINT `fk_department_manager`
        FOREIGN KEY (`manager_id`) REFERENCES `employees` (`id`) ON DELETE SET NULL;

-- ---------------------------------------------------------------------------
-- 3. 审批流程模板与步骤
-- ---------------------------------------------------------------------------
CREATE TABLE `approval_flows` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `type` VARCHAR(30) NOT NULL COMMENT '申请类型：LEAVE/EXPENSE/TRIP/PROCUREMENT/SEAL',
    `name` VARCHAR(100) NOT NULL COMMENT '流程名称',
    `description` VARCHAR(300) NULL COMMENT '流程说明',
    `enabled` BIT(1) NOT NULL DEFAULT b'1' COMMENT '是否启用',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `updated_at` DATETIME(6) NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_flow_type` (`type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批流程模板';

CREATE TABLE `approval_flow_steps` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `flow_id` BIGINT NOT NULL COMMENT '所属流程',
    `step_order` INT NOT NULL COMMENT '节点顺序，从 1 开始',
    `step_name` VARCHAR(60) NOT NULL COMMENT '节点名称',
    `approver_role` VARCHAR(20) NOT NULL COMMENT '审批角色',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_flow_step_order` (`flow_id`, `step_order`),
    CONSTRAINT `fk_step_flow` FOREIGN KEY (`flow_id`) REFERENCES `approval_flows` (`id`) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批流程步骤';

-- ---------------------------------------------------------------------------
-- 4. 申请主表
-- ---------------------------------------------------------------------------
CREATE TABLE `applications` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `applicant_name` VARCHAR(50),
    `applicant_no` VARCHAR(20),
    `applicant_position` VARCHAR(60),
    `applicant_department` VARCHAR(80),
    `applicant_department_id` BIGINT,
    `submission_id` VARCHAR(36) NULL,
    `application_no` VARCHAR(30) NULL COMMENT '申请编号，格式 OAyyyyMMdd00001',
    `type` VARCHAR(30) NOT NULL COMMENT '申请类型',
    `title` VARCHAR(120) NOT NULL COMMENT '申请标题',
    `reason` VARCHAR(2000) NOT NULL COMMENT '申请事由',
    `amount` DECIMAL(12, 2) NULL COMMENT '金额（费用报销、采购）',
    `start_date` DATE NULL COMMENT '开始日期（请假、出差）',
    `end_date` DATE NULL COMMENT '结束日期（请假、出差）',
    `priority` VARCHAR(20) NOT NULL COMMENT '紧急程度：NORMAL/URGENT',
    `status` VARCHAR(20) NOT NULL COMMENT '状态：PENDING/APPROVED/REJECTED/WITHDRAWN',
    `current_step` INT NOT NULL COMMENT '当前审批节点序号',
    `total_steps` INT NOT NULL COMMENT '审批节点总数',
    `applicant_id` BIGINT NOT NULL COMMENT '申请人',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `submitted_at` DATETIME(6) NULL COMMENT '提交时间',
    `completed_at` DATETIME(6) NULL COMMENT '办结时间',
    `updated_at` DATETIME(6) NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_application_submission` (`applicant_id`, `submission_id`),
    UNIQUE KEY `uk_application_no` (`application_no`),
    KEY `idx_application_applicant` (`applicant_id`, `status`),
    KEY `idx_application_status_created` (`status`, `created_at`),
    KEY `idx_application_type` (`type`),
    CONSTRAINT `fk_application_applicant` FOREIGN KEY (`applicant_id`) REFERENCES `employees` (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批申请';

-- ---------------------------------------------------------------------------
-- 5. 审批任务（一次申请提交时按流程快照生成）
-- ---------------------------------------------------------------------------
CREATE TABLE `approval_tasks` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `application_id` BIGINT NOT NULL COMMENT '所属申请',
    `step_order` INT NOT NULL COMMENT '节点顺序',
    `step_name` VARCHAR(60) NOT NULL COMMENT '节点名称快照',
    `approver_role` VARCHAR(20) NOT NULL COMMENT '审批角色',
    `approver_id` BIGINT NULL COMMENT '实际审批人；角色池待审批时为 NULL',
    `status` VARCHAR(20) NOT NULL COMMENT '状态：WAITING/PENDING/APPROVED/REJECTED/CANCELLED',
    `comment` VARCHAR(500) NULL COMMENT '审批意见',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `handled_at` DATETIME(6) NULL COMMENT '处理时间',
    PRIMARY KEY (`id`),
    KEY `idx_task_application` (`application_id`, `step_order`),
    KEY `idx_task_pending_role` (`status`, `approver_role`),
    KEY `idx_task_pending_approver` (`status`, `approver_id`),
    CONSTRAINT `fk_task_application` FOREIGN KEY (`application_id`) REFERENCES `applications` (`id`),
    CONSTRAINT `fk_task_approver` FOREIGN KEY (`approver_id`) REFERENCES `employees` (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批任务';

-- ---------------------------------------------------------------------------
-- 6. 站内消息
-- ---------------------------------------------------------------------------
CREATE TABLE `notifications` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `recipient_id` BIGINT NOT NULL COMMENT '接收人',
    `title` VARCHAR(160) NOT NULL COMMENT '消息标题',
    `content` VARCHAR(1000) NOT NULL COMMENT '消息内容',
    `type` VARCHAR(20) NOT NULL COMMENT '类型：APPROVAL/TODO/SYSTEM',
    `link` VARCHAR(200) NULL COMMENT '站内跳转链接',
    `is_read` BIT(1) NOT NULL DEFAULT b'0' COMMENT '是否已读',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_notification_recipient_read` (`recipient_id`, `is_read`, `created_at`),
    CONSTRAINT `fk_notification_recipient` FOREIGN KEY (`recipient_id`) REFERENCES `employees` (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '站内消息';

-- ---------------------------------------------------------------------------
-- 7. 审计日志
-- ---------------------------------------------------------------------------
CREATE TABLE `audit_logs` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `actor_id` BIGINT NULL COMMENT '操作人；系统任务为 NULL',
    `action` VARCHAR(40) NOT NULL COMMENT '操作类型',
    `target_type` VARCHAR(40) NULL COMMENT '对象类型',
    `target_id` BIGINT NULL COMMENT '对象 ID',
    `detail` VARCHAR(1000) NULL COMMENT '操作详情',
    `ip_address` VARCHAR(64) NULL COMMENT '客户端 IP',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_audit_created` (`created_at`),
    KEY `idx_audit_action` (`action`),
    KEY `idx_audit_actor` (`actor_id`),
    CONSTRAINT `fk_audit_actor` FOREIGN KEY (`actor_id`) REFERENCES `employees` (`id`) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审计日志';
