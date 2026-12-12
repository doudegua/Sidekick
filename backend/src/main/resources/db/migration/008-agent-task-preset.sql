-- ===========================================================================
-- 008 —— agent_task 增加数字员工预设字段
--
-- 这是改旧表，按项目约定放 db/migration/，手动执行一次；
-- 不要塞进 schema.sql（每次启动重放，ALTER 不幂等会炸）。
-- 新表 db_agent_action 是 CREATE TABLE IF NOT EXISTS，已经放在 schema.sql。
-- ===========================================================================

ALTER TABLE db_agent_task
    ADD COLUMN preset VARCHAR(32) NOT NULL DEFAULT 'customer' COMMENT '数字员工预设'
    AFTER user_id;
