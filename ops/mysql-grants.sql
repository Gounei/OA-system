-- 官方镜像为应用账号授予整库权限。建表结束后只保留业务数据读写。
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'flowoa_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON flowoa.* TO 'flowoa_app'@'%';
