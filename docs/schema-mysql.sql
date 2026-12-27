-- FlowOA 企业员工 OA 审批管理系统 · MySQL 8.x 建表脚本
-- 默认开发环境使用 H2 文件数据库，无需执行本脚本；切换到 mysql profile 时可先执行本文件。
-- 仅创建缺失的表，不执行清库、删表或覆盖已有数据。旧表升级需另行迁移。
-- MySQL 空库首次启动只创建初始管理员和流程模板，不写入演示账号或单据。

CREATE DATABASE IF NOT EXISTS `flowoa`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE `flowoa`;

SET NAMES utf8mb4;

-- 部门和员工互相引用。仅在创建空部门表时暂时允许引用稍后创建的员工表。
SET @oa_previous_checks = @@SESSION.foreign_key_checks;
SET SESSION foreign_key_checks = 0;

-- ---------------------------------------------------------------------------
-- 1. 部门表
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `departments` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code` VARCHAR(30) NOT NULL COMMENT '部门编码',
    `name` VARCHAR(80) NOT NULL COMMENT '部门名称',
    `description` VARCHAR(300) NULL COMMENT '部门简介',
    `delegate_id` BIGINT NULL COMMENT '指定代理经理',
    `manager_id` BIGINT NULL COMMENT '部门负责人（员工 ID）',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `updated_at` DATETIME(6) NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    parent_id BIGINT NULL COMMENT '上级部门',
    revision BIGINT NOT NULL DEFAULT 0 COMMENT '部门编辑版本',
    INDEX idx_department_parent (parent_id),
    CONSTRAINT fk_department_parent FOREIGN KEY (parent_id) REFERENCES departments (id) ON DELETE RESTRICT,
    UNIQUE KEY `uk_department_code` (`code`),
    UNIQUE KEY `uk_department_name` (`name`),
    KEY `idx_department_manager` (`manager_id`),
    CONSTRAINT `fk_department_delegate` FOREIGN KEY (`delegate_id`) REFERENCES `employees` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_department_manager` FOREIGN KEY (`manager_id`) REFERENCES `employees` (`id`) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '部门';
SET SESSION foreign_key_checks = @oa_previous_checks;

-- ---------------------------------------------------------------------------
-- 2. 员工表（同时承担登录账号与角色权限）
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `employees` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `revision` BIGINT NOT NULL DEFAULT 0 COMMENT '员工编辑版本',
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

-- ---------------------------------------------------------------------------
-- 3. 审批流程模板与步骤
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `approval_flows` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `type` VARCHAR(30) NOT NULL COMMENT '申请类型：LEAVE/EXPENSE/TRIP/PROCUREMENT/SEAL/ROOM',
    `name` VARCHAR(100) NOT NULL COMMENT '流程名称',
    `description` VARCHAR(300) NULL COMMENT '流程说明',
    `enabled` BIT(1) NOT NULL DEFAULT b'1' COMMENT '是否启用',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `updated_at` DATETIME(6) NULL COMMENT '更新时间',
    threshold_value DECIMAL(12,2) NULL,
    revision BIGINT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_flow_type` (`type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批流程模板';

CREATE TABLE IF NOT EXISTS `approval_flow_steps` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `flow_id` BIGINT NOT NULL COMMENT '所属流程',
    `step_order` INT NOT NULL COMMENT '节点顺序，从 1 开始',
    `step_name` VARCHAR(60) NOT NULL COMMENT '节点名称',
    `approver_role` VARCHAR(20) NOT NULL COMMENT '审批角色',
    route VARCHAR(10) NULL,
    joint_review BIT(1) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_flow_step_order` (`flow_id`, `step_order`),
    CONSTRAINT `fk_step_flow` FOREIGN KEY (`flow_id`) REFERENCES `approval_flows` (`id`) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '审批流程步骤';

-- ---------------------------------------------------------------------------
-- 4. 申请主表
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `applications` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `applicant_name` VARCHAR(50),
    `applicant_no` VARCHAR(20),
    `applicant_position` VARCHAR(60),
    `applicant_department` VARCHAR(80),
    `applicant_department_id` BIGINT,
    `business_data` LONGTEXT NULL,
    execution_open BIT(1) NULL,
    execution_owner_id BIGINT NULL,
    KEY idx_execution_owner (execution_owner_id, status, type),
    CONSTRAINT fk_execution_owner FOREIGN KEY (execution_owner_id) REFERENCES employees(id),
    KEY idx_execution_open (execution_open, type, applicant_id),
    `previous_id` BIGINT NULL,
    `trip_id` BIGINT NULL,
    `file_fingerprint` VARCHAR(64) NULL,
    `receipt_no` VARCHAR(64) NULL,
    `paid_at` DATETIME(6) NULL,
    `paid_by` VARCHAR(60) NULL,
    `submission_id` VARCHAR(36) NULL,
    `application_no` VARCHAR(30) NULL COMMENT '申请编号，格式 OAyyyyMMdd00001',
    `type` VARCHAR(30) NOT NULL COMMENT '申请类型',
    `title` VARCHAR(120) NOT NULL COMMENT '申请标题',
    `reason` VARCHAR(2000) NOT NULL COMMENT '申请事由',
    `amount` DECIMAL(12, 2) NULL COMMENT '金额（费用报销、采购）',
    `start_date` DATE NULL COMMENT '开始日期（请假、出差）',
    `end_date` DATE NULL COMMENT '结束日期（请假、出差）',
    `priority` VARCHAR(20) NOT NULL COMMENT '紧急程度：NORMAL/URGENT',
    `status` VARCHAR(20) NOT NULL COMMENT '状态：PENDING/APPROVED/RETURNED/REJECTED/WITHDRAWN',
    `current_step` INT NOT NULL COMMENT '当前审批节点序号',
    `total_steps` INT NOT NULL COMMENT '审批节点总数',
    `applicant_id` BIGINT NOT NULL COMMENT '申请人',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    `submitted_at` DATETIME(6) NULL COMMENT '提交时间',
    `completed_at` DATETIME(6) NULL COMMENT '办结时间',
    `updated_at` DATETIME(6) NULL COMMENT '更新时间',
    route_note VARCHAR(160) NULL,
    flow_revision BIGINT NULL,
    flow_published_at DATETIME(6) NULL,
    initial_copies VARCHAR(500) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY uk_application_previous (previous_id),
    UNIQUE KEY uk_application_receipt (receipt_no),
    KEY idx_agenda (applicant_id, start_date, end_date),
    KEY idx_trip (trip_id),
    KEY idx_payments (type, status, paid_at),
    CONSTRAINT fk_application_previous FOREIGN KEY (previous_id) REFERENCES applications(id),
    CONSTRAINT fk_application_trip FOREIGN KEY (trip_id) REFERENCES applications(id),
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
CREATE TABLE IF NOT EXISTS `approval_tasks` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `application_id` BIGINT NOT NULL COMMENT '所属申请',
    `step_order` INT NOT NULL COMMENT '节点顺序',
    `step_name` VARCHAR(60) NOT NULL COMMENT '节点名称快照',
    `approver_role` VARCHAR(20) NOT NULL COMMENT '审批角色',
    `approver_id` BIGINT NULL COMMENT '实际审批人；角色池待审批时为 NULL',
    `status` VARCHAR(20) NOT NULL COMMENT '状态：WAITING/PENDING/APPROVED/RETURNED/REJECTED/CANCELLED',
    `comment` VARCHAR(500) NULL COMMENT '审批意见',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    activated_at DATETIME(6) NULL COMMENT '实际进入待办的时间，历史值未知时为空',
    reminded_at DATETIME(6) NULL,
    `handled_at` DATETIME(6) NULL COMMENT '处理时间',
    joint_review BIT(1) NULL,
    add_position VARCHAR(10) NULL,
    requested_by VARCHAR(60) NULL,
    add_reason VARCHAR(300) NULL,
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
CREATE TABLE IF NOT EXISTS `notifications` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `recipient_id` BIGINT NOT NULL COMMENT '接收人',
    `title` VARCHAR(160) NOT NULL COMMENT '消息标题',
    `content` VARCHAR(1000) NOT NULL COMMENT '消息内容',
    `type` VARCHAR(20) NOT NULL COMMENT '类型：APPROVAL/TODO/SYSTEM',
    `link` VARCHAR(200) NULL COMMENT '站内跳转链接',
    source_type VARCHAR(24) NULL,
    source_id BIGINT NULL,
    approval_task_id BIGINT NULL,
    KEY idx_notice_source (source_type, source_id, approval_task_id),
    `is_read` BIT(1) NOT NULL DEFAULT b'0' COMMENT '是否已读',
    `created_at` DATETIME(6) NOT NULL COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_notification_recipient_read` (`recipient_id`, `is_read`, `created_at`),
    KEY `idx_notification_timeline` (`recipient_id`, `created_at`, `id`),
    CONSTRAINT `fk_notification_recipient` FOREIGN KEY (`recipient_id`) REFERENCES `employees` (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '站内消息';

-- ---------------------------------------------------------------------------
-- 7. 审计日志
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `audit_logs` (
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

CREATE TABLE IF NOT EXISTS meeting_rooms (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(60) NOT NULL,
    capacity INT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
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

CREATE TABLE IF NOT EXISTS room_bookings (
    application_id BIGINT NOT NULL,
    room_id BIGINT NOT NULL,
    room_name VARCHAR(60) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    location VARCHAR(200) NOT NULL,
    notes VARCHAR(1000) NOT NULL,
    guest_ids VARCHAR(1050) NOT NULL,
    guest_names VARCHAR(3000) NOT NULL,
    seats INT NOT NULL,
    original_event_id BIGINT,
    original_revision BIGINT,
    event_id BIGINT,
    PRIMARY KEY (application_id),
    KEY idx_booking_interval (room_id, starts_at, ends_at),
    KEY idx_booking_original (original_event_id),
    KEY idx_booking_event (event_id),
    CONSTRAINT fk_booking_application FOREIGN KEY (application_id) REFERENCES applications(id),
    CONSTRAINT fk_booking_room FOREIGN KEY (room_id) REFERENCES meeting_rooms(id),
    CONSTRAINT fk_booking_original FOREIGN KEY (original_event_id) REFERENCES calendar_events(id),
    CONSTRAINT fk_booking_event FOREIGN KEY (event_id) REFERENCES calendar_events(id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会议室预约申请快照及生效日程';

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

CREATE TABLE IF NOT EXISTS direct_messages (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    sender_id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    client_id VARCHAR(36) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    sent_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    UNIQUE KEY uk_chat_request (sender_id, client_id),
    KEY idx_chat_pair (sender_id, recipient_id, id),
    KEY idx_chat_unread (recipient_id, read_at, sender_id, id),
    CONSTRAINT fk_chat_sender FOREIGN KEY (sender_id) REFERENCES employees(id),
    CONSTRAINT fk_chat_recipient FOREIGN KEY (recipient_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS company_chat_rooms (
    code VARCHAR(16) NOT NULL PRIMARY KEY,
    last_sent_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS company_messages (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    sender_id BIGINT NOT NULL,
    client_id VARCHAR(36) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    sent_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_company_chat_request (sender_id, client_id),
    KEY idx_company_chat_sent (sent_at, id),
    CONSTRAINT fk_company_sender FOREIGN KEY (sender_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS company_read_cursors (
    employee_id BIGINT NOT NULL PRIMARY KEY,
    message_id BIGINT NOT NULL,
    message_at DATETIME(6) NOT NULL,
    read_at DATETIME(6) NOT NULL,
    KEY idx_company_cursor_message (message_id),
    CONSTRAINT fk_company_cursor_employee FOREIGN KEY (employee_id) REFERENCES employees(id),
    CONSTRAINT fk_company_cursor_message FOREIGN KEY (message_id) REFERENCES company_messages(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS workspace_favorites (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    path VARCHAR(120) NOT NULL,
    UNIQUE KEY uk_favorite_owner_path (owner_id, path),
    CONSTRAINT fk_favorite_employee FOREIGN KEY (owner_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

-- 任务及进展。来源通过独立业务记录校验，正文不会自动复制进任务。
CREATE TABLE IF NOT EXISTS work_tasks (
    id BIGINT NOT NULL AUTO_INCREMENT,
    revision BIGINT NOT NULL DEFAULT 0,
    creator_id BIGINT NOT NULL,
    supervisor_id BIGINT NULL,
    assignee_id BIGINT NOT NULL,
    client_id VARCHAR(36) NOT NULL,
    title VARCHAR(120) NOT NULL,
    details VARCHAR(2000) NOT NULL,
    due_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    status VARCHAR(12) NOT NULL,
    review_required BIT(1) NULL DEFAULT NULL,
    meeting_id BIGINT,
    message_id BIGINT,
    application_id BIGINT,
    PRIMARY KEY (id),
    UNIQUE KEY uk_work_request (creator_id, client_id),
    INDEX ix_supervised_work (supervisor_id, status, due_at),
    CONSTRAINT fk_work_supervisor FOREIGN KEY (supervisor_id) REFERENCES employees(id),
    INDEX ix_assigned_work (assignee_id, status, due_at),
    INDEX ix_created_work (creator_id, status, due_at),
    INDEX ix_meeting_work (meeting_id),
    CONSTRAINT fk_work_creator FOREIGN KEY (creator_id) REFERENCES employees(id),
    CONSTRAINT fk_work_owner FOREIGN KEY (assignee_id) REFERENCES employees(id),
    CONSTRAINT ck_work_task_status CHECK (status IN ('OPEN', 'DOING', 'REVIEW', 'DONE', 'CANCELLED')),
    CONSTRAINT ck_work_origin CHECK ((meeting_id IS NOT NULL) + (message_id IS NOT NULL) +
                                      (application_id IS NOT NULL) <= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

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

-- 全局安全策略。未配置时默认开启聊天水印，管理员首次关闭时写入。
CREATE TABLE IF NOT EXISTS security_settings (
    id BIGINT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    chat_watermark_enabled BIT(1) NOT NULL DEFAULT b'1',
    PRIMARY KEY (id),
    CONSTRAINT ck_security_settings_company CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '全局安全设置';
