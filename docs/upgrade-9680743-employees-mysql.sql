-- 已部署的 MySQL 实例升级员工档案版本控制时执行一次。历史员工从版本 0 开始。
ALTER TABLE employees ADD COLUMN revision BIGINT NOT NULL DEFAULT 0 COMMENT '员工编辑版本';
