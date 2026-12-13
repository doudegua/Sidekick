-- ===========================================================================
-- schema.sql —— 每次应用启动都会执行（application.yaml 里 spring.sql.init.mode=always）
--
-- ⚠️ 所以这个文件里只能放幂等的语句。
--    CREATE TABLE IF NOT EXISTS 是幂等的，跑一百遍结果一样；
--    ALTER TABLE ... ADD COLUMN 不是 —— 第二次跑就报 Duplicate column name，
--    而 spring.sql.init 默认不吞异常，结果是应用直接起不来。
--
-- 增量改动请放到 db/migration/ 下面，手动执行一次，不要加进这个文件。
-- 想要自动化就上 Flyway / Liquibase，它们各自有版本表来保证只跑一次。
--
-- 分界线：
--   新表   → 写在这个文件里，每次启动自动补建。
--   改旧表 → 写进 db/migration/，ALTER 不幂等，重放必炸。
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 账号主体。对应 entity/dto/Account.java
--
-- 唯一索引不只是"防重"：它是注册时并发抢同一个用户名的最后一道防线。
-- 应用层"先查有没有再插入"中间有窗口，真正兜底的是这两个索引。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_account (
    id                INT          NOT NULL AUTO_INCREMENT,
    username          VARCHAR(255)          DEFAULT NULL,
    password          VARCHAR(255)          DEFAULT NULL COMMENT 'BCrypt 哈希，不是明文',
    email             VARCHAR(255)          DEFAULT NULL,
    role              VARCHAR(255)          DEFAULT NULL,
    registration_date DATETIME              DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY unique_name (username),
    UNIQUE KEY unique_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号';

-- ---------------------------------------------------------------------------
-- 账号资料。和 db_account 是 1:1，用同一个 id 关联（不单开关联列）：
--   db_account_details.id == db_account.id
--
-- 有意没有外键约束（全项目都没有）。好处是删号/建号顺序自由、灌测试数据方便；
-- 代价是删 db_account 不会连带删这张，得靠应用层手工级联。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_account_details (
    id               INT         NOT NULL,
    -- 实体里 gender 是 primitive int（没有"未设置"状态），所以这列不能留 NULL：
    -- 一行 gender 为 NULL 的记录会让 MyBatis 构造器映射在拆箱时抛 NPE。
    -- 注册时写死 0（男），和这里的默认值一致。
    gender           TINYINT     NOT NULL DEFAULT 0 COMMENT '0男 1女 2直升机（前端三选一）',
    phone            VARCHAR(255)         DEFAULT NULL,
    qq               VARCHAR(255)         DEFAULT NULL,
    wx               VARCHAR(255)         DEFAULT NULL COMMENT '实体类没映射它，保留原样',
    description      VARCHAR(255)         DEFAULT NULL COMMENT '个人简介，纯文本展示',
    avatar           VARCHAR(255)         DEFAULT NULL COMMENT '存 db_image_storage.image_key，不是 URL',
    -- 隐私开关。DEFAULT 1 是刻意的：升级那一刻所有老用户的资料在全公开状态，
    -- 默认 0 会让他们的主页同时变空 —— 那是事故，不是功能。
    show_gender      TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否公开性别',
    show_phone       TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否公开手机号',
    show_qq          TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否公开 QQ',
    show_description TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否公开简介',
    show_topics      TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否公开我发的帖子列表',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号资料与隐私开关';

-- ---------------------------------------------------------------------------
-- 图片（头像）。对应 entity/dto/ImageStorage.java
--
-- image_key 是 UUID，同时是取图 URL /api/image/{key} 里的标识。
-- content_type 是服务端按文件头判定的类型，不信客户端上传时声明的。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_image_storage (
    id            INT AUTO_INCREMENT PRIMARY KEY,
    uid           INT          NOT NULL                COMMENT '上传者 db_account.id',
    image_key     VARCHAR(64)  NOT NULL                COMMENT 'UUID，同时是取图 URL 里的标识',
    original_name VARCHAR(255) NOT NULL DEFAULT ''     COMMENT '用户上传时的原始文件名',
    content_type  VARCHAR(64)  NOT NULL                COMMENT '服务端按文件头判定的类型，不信客户端',
    size          INT          NOT NULL                COMMENT '字节数',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
    UNIQUE KEY uk_image_key (image_key),
    KEY idx_uid_created (uid, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='图片存储';

-- ---------------------------------------------------------------------------
-- agent 任务。对应 entity/dto/AgentTask.java
--
-- session_id 是业务任务与 DSH 会话的映射：一任务一会话，由应用生成后固定下来。
-- DSH 那边未知 sessionId 会惰性建会话，所以这里不需要"先建会话"的步骤。
--
-- status 是状态机的唯一真相，取值见 AgentTaskStatus。
-- 接 RabbitMQ 之后，PENDING -> RUNNING 的迁移会移到 worker 里，表结构不用变。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_agent_task (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    user_id       INT          NOT NULL                COMMENT '发起人 db_account.id',
    preset        VARCHAR(32)  NOT NULL DEFAULT 'customer' COMMENT '数字员工预设',
    session_id    VARCHAR(64)  NOT NULL                COMMENT 'DSH session id；一任务一会话',
    prompt        TEXT         NOT NULL                COMMENT '提交给 agent 的任务内容',
    status        VARCHAR(16)  NOT NULL                COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/TIMEOUT/ERROR',
    result        MEDIUMTEXT            DEFAULT NULL   COMMENT '最终回复文本',
    error_code    VARCHAR(64)           DEFAULT NULL   COMMENT '失败时的错误码，例如 MISSING_CREDENTIAL',
    error_message VARCHAR(1024)         DEFAULT NULL   COMMENT '失败原因，给日志和前端看',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    started_at    DATETIME              DEFAULT NULL   COMMENT 'worker 开始执行的时间',
    finished_at   DATETIME              DEFAULT NULL   COMMENT '终态写入的时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_session (session_id),
    KEY idx_user_created (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='agent 任务';

-- ---------------------------------------------------------------------------
-- 客服场景 mock 业务表（customer / product / customer_order / service_ticket /
-- knowledge_article）。
--
-- 这些表是"信息周转"的载体：客户画像、订单、工单、知识库都是读多写少的热点数据，
-- 也是 agent 工具要查的东西。数据由 perf/mock/generate_mock_data.py 生成，
-- 表结构进 schema.sql 保证换机器能重放。
-- ---------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS db_customer (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    name           VARCHAR(64)  NOT NULL,
    phone          VARCHAR(32)  NOT NULL,
    city           VARCHAR(32)  NOT NULL DEFAULT '',
    level          TINYINT      NOT NULL DEFAULT 0 COMMENT '0普通 1银 2金 3钻石',
    vip            TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '热点标记：压测时高价值客户集中打',
    total_spend    DECIMAL(12,2) NOT NULL DEFAULT 0,
    last_active_at DATETIME              DEFAULT NULL,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_level_vip (level, vip),
    KEY idx_last_active (last_active_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户';

CREATE TABLE IF NOT EXISTS db_customer_order (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    customer_id  BIGINT        NOT NULL,
    order_no     VARCHAR(32)   NOT NULL,
    product_name VARCHAR(128)  NOT NULL,
    amount       DECIMAL(10,2) NOT NULL,
    status       VARCHAR(16)   NOT NULL COMMENT 'PAID/SHIPPED/REFUNDING/REFUNDED/CLOSED',
    channel      VARCHAR(16)   NOT NULL DEFAULT '淘宝' COMMENT '淘宝/京东/抖音/小程序',
    created_at   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_no (order_no),
    KEY idx_customer_created (customer_id, created_at),
    KEY idx_status_created (status, created_at),
    KEY idx_channel_created (channel, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户订单';

CREATE TABLE IF NOT EXISTS db_service_ticket (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    customer_id BIGINT       NOT NULL,
    order_id    BIGINT                DEFAULT NULL,
    type        VARCHAR(16)  NOT NULL COMMENT '咨询/物流/售后/投诉',
    status      VARCHAR(16)  NOT NULL COMMENT 'OPEN/PROCESSING/RESOLVED/CLOSED',
    priority    TINYINT      NOT NULL DEFAULT 1 COMMENT '1低 2中 3高',
    content     VARCHAR(512) NOT NULL,
    assignee    VARCHAR(32)  NOT NULL DEFAULT '',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_customer_created (customer_id, created_at),
    KEY idx_status_created (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客服工单';

CREATE TABLE IF NOT EXISTS db_knowledge_article (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    title      VARCHAR(200) NOT NULL,
    category   VARCHAR(32)  NOT NULL,
    content    TEXT         NOT NULL,
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_category (category)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库文章';


-- ---------------------------------------------------------------------------
-- agent 建议动作的落地记录。数字员工的输出里带"建议动作"，
-- 坐席点一下按钮就写一条，既形成待办，也是之后做效果归因的日志基础。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_agent_action (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    task_id    BIGINT       NOT NULL COMMENT '来源任务 db_agent_task.id',
    user_id    INT          NOT NULL COMMENT '操作人 db_account.id',
    type       VARCHAR(32)  NOT NULL COMMENT 'follow_up/copy_reply/research/other',
    payload    VARCHAR(2000)         DEFAULT NULL COMMENT '动作内容，JSON 字符串',
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_task (task_id),
    KEY idx_user_created (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='agent 建议动作记录';


-- ---------------------------------------------------------------------------
-- 工单操作审计。状态流转、指派、创建都写一条，
-- 客服工作台展示时间线，也用来算处理时长和操作留痕。
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_ticket_action (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id    BIGINT       NOT NULL COMMENT '工单 db_service_ticket.id',
    operator_id  INT          NOT NULL COMMENT '操作人 db_account.id；0 表示 agent',
    action       VARCHAR(32)  NOT NULL COMMENT 'CREATE/ASSIGN/TRANSITION',
    from_status  VARCHAR(16)           DEFAULT NULL,
    to_status    VARCHAR(16)           DEFAULT NULL,
    note         VARCHAR(512)          DEFAULT NULL,
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ticket_created (ticket_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单操作审计';
