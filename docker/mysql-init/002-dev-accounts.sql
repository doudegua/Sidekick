-- ===========================================================================
-- 开发账号种子（仅用于 docker-compose 起的本地演示库）
--
-- 生产环境不要用这两个账号。密码分别是 123456 / demo123 的 BCrypt 哈希。
-- schema.sql 由 compose 挂到 /docker-entrypoint-initdb.d/001，首次启动自动建表；
-- 这个文件在空库初始化时执行一次（MySQL 的 initdb 只在数据卷为空时跑）。
-- ===========================================================================

INSERT IGNORE INTO db_account (id, username, password, email, role, registration_date)
VALUES
    (1, 'admin', '$2y$10$QsBe702L4nNPgUpL7a8j6ONKdsCYqI9kTmpEE2mSQooebsdzBo6EK',
     'admin@example.com', 'USER', NOW()),
    (2, 'demo', '$2y$10$v2p98xvJ7v3PfN6xM8.pcuVETNlx4ZYWTbdcbK4QXpsqvGbHnyJmO',
     'demo@example.com', 'USER', NOW());

INSERT IGNORE INTO db_account_details (id, gender) VALUES (1, 0), (2, 0);
