-- 在已选中的 OA 业务库执行。保留已有的按未读状态筛选索引。
-- 全部消息按创建时间和主键倒序排列，跳过同名或前缀等效的索引。
SET @oa_timeline_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'notifications'
      AND is_visible = 'YES' AND seq_in_index <= 3
    GROUP BY index_name
    HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index) = 'recipient_id,created_at,id'
       AND COUNT(DISTINCT CASE WHEN seq_in_index >= 2 THEN collation END) = 1
), 'SELECT 1', 'CREATE INDEX idx_notification_timeline ON notifications (recipient_id, created_at, id)');
PREPARE oa_timeline FROM @oa_timeline_ddl;
EXECUTE oa_timeline;
DEALLOCATE PREPARE oa_timeline;
SET @oa_timeline_ddl = NULL;
