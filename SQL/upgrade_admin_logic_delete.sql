-- MySQL 8，适用于已有三张归档表的 admin 库。新库直接使用 hauyne_admin_dev.sql。
-- 先备份并暂停写入，选中目标库后用同一会话依次执行。DDL 隐式提交，遇错请停止并核查。
-- 可重复执行。列顺序不影响按列名归档和恢复。
-- 旧数据未记录的 is_builtin 沿用业务表默认值 0。图标、User-Agent 及缺失的删除审计信息保留 NULL。
SET NAMES utf8mb4;

-- 先确认使用的是预期的归档表。以下查询不读取业务数据。
SELECT id, is_enabled, description FROM _deleted_hyn_sys_dict_type LIMIT 0;
SELECT id, is_enabled, dict_type_id FROM _deleted_hyn_sys_dict_item LIMIT 0;
SELECT id, fail_reason, os_name FROM _deleted_hyn_sys_login_history LIMIT 0;

SELECT CONCAT_WS(', ',
    IF(MAX(column_name = 'is_builtin'), NULL,
       'ADD COLUMN is_builtin tinyint NOT NULL DEFAULT 0 COMMENT ''是否系统内置（0=否，1=是）'' AFTER is_enabled'),
    IF(MAX(column_name = 'icon_type'), NULL,
       'ADD COLUMN icon_type varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT ''图标类型'' AFTER is_builtin'),
    IF(MAX(column_name = 'deleted_by'), NULL,
       'ADD COLUMN deleted_by bigint NULL COMMENT ''删除者的用户id'''),
    IF(MAX(column_name = 'deleted_time'), NULL,
       'ADD COLUMN deleted_time datetime NULL COMMENT ''删除时间''')
) INTO @archive_changes
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = '_deleted_hyn_sys_dict_type';

SET @archive_sql = IF(@archive_changes = '', 'SELECT 1', CONCAT('ALTER TABLE _deleted_hyn_sys_dict_type ', @archive_changes));
PREPARE archive_stmt FROM @archive_sql;
EXECUTE archive_stmt;
DEALLOCATE PREPARE archive_stmt;

SELECT CONCAT_WS(', ',
    IF(MAX(column_name = 'is_builtin'), NULL,
       'ADD COLUMN is_builtin tinyint NOT NULL DEFAULT 0 COMMENT ''是否系统内置（0=否，1=是）'' AFTER is_enabled'),
    IF(MAX(column_name = 'icon'), NULL,
       'ADD COLUMN icon varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT ''图标'' AFTER is_builtin'),
    IF(MAX(column_name = 'deleted_by'), NULL,
       'ADD COLUMN deleted_by bigint NULL COMMENT ''删除者的用户id'''),
    IF(MAX(column_name = 'deleted_time'), NULL,
       'ADD COLUMN deleted_time datetime NULL COMMENT ''删除时间''')
) INTO @archive_changes
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = '_deleted_hyn_sys_dict_item';

SET @archive_sql = IF(@archive_changes = '', 'SELECT 1', CONCAT('ALTER TABLE _deleted_hyn_sys_dict_item ', @archive_changes));
PREPARE archive_stmt FROM @archive_sql;
EXECUTE archive_stmt;
DEALLOCATE PREPARE archive_stmt;

-- 旧版登录记录使用 created_time 保存登录时间。如果两列已经并存，保留两列及已有的 login_time。
-- 此时严格校验会报告多出的 created_time。请先备份并核对历史数据，迁移后再人工移除旧列。
SELECT COUNT(*) = 2 INTO @archive_both_times
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = '_deleted_hyn_sys_login_history'
  AND column_name IN ('created_time', 'login_time');

SET @archive_sql = IF(@archive_both_times,
    'UPDATE _deleted_hyn_sys_login_history SET login_time = created_time WHERE login_time IS NULL AND created_time IS NOT NULL',
    'SELECT 1');
PREPARE archive_stmt FROM @archive_sql;
EXECUTE archive_stmt;
DEALLOCATE PREPARE archive_stmt;

-- 不使用当前时间伪造登录时间。旧版直接重命名，缺少可用时间的自定义表应先人工核对。
SELECT CONCAT_WS(', ',
    IF(MAX(column_name = 'user_agent'), NULL,
       'ADD COLUMN user_agent varchar(1024) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT ''原始User-Agent字符串'' AFTER os_name'),
    IF(MAX(column_name = 'login_time'), NULL,
       CONCAT('CHANGE COLUMN created_time login_time ', COALESCE(MAX(IF(column_name = 'created_time', column_type, NULL)), 'datetime'),
              ' NOT NULL COMMENT ''登录时间''')),
    IF(@archive_both_times AND MAX(column_name = 'created_time' AND is_nullable = 'NO' AND column_default IS NULL),
       CONCAT('MODIFY COLUMN created_time ', MAX(IF(column_name = 'created_time', column_type, NULL)),
              ' NULL COMMENT ''旧版创建时间'''), NULL),
    IF(MAX(column_name = 'login_time' AND is_nullable = 'YES'),
       CONCAT('MODIFY COLUMN login_time ', MAX(IF(column_name = 'login_time', column_type, NULL)),
              ' NOT NULL COMMENT ''登录时间'''), NULL),
    IF(MAX(column_name = 'fail_reason' AND is_nullable = 'NO'),
       CONCAT('MODIFY COLUMN fail_reason ',
              MAX(IF(column_name = 'fail_reason', CONCAT(column_type, ' CHARACTER SET ', character_set_name, ' COLLATE ', collation_name), NULL)),
              ' NULL DEFAULT NULL COMMENT ''失败原因'''), NULL),
    IF(MAX(column_name = 'deleted_by'), NULL,
       'ADD COLUMN deleted_by bigint NULL COMMENT ''删除者的用户id'''),
    IF(MAX(column_name = 'deleted_time'), NULL,
       'ADD COLUMN deleted_time datetime NULL COMMENT ''删除时间''')
) INTO @archive_changes
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = '_deleted_hyn_sys_login_history';

SET @archive_sql = IF(@archive_changes = '', 'SELECT 1', CONCAT('ALTER TABLE _deleted_hyn_sys_login_history ', @archive_changes));
PREPARE archive_stmt FROM @archive_sql;
EXECUTE archive_stmt;
DEALLOCATE PREPARE archive_stmt;
