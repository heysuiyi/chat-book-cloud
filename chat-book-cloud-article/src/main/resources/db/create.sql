SET NAMES utf8mb4;

create table article
(
    id            int auto_increment comment '主键id'
        primary key,
    workspace_draft_id int null,
    moderation_id int null,
    user_id       int                                    not null comment '作者id',
    user_name     varchar(30)  default ''                not null,
    title         varchar(48)  default ''                not null comment '标题',
    cover         varchar(255) default ''                not null comment '封面图',
    category      tinyint      default 4                 not null comment '分类 0-后端 1-前端 2-MySQL 3-算法 4-other',
    content_type  tinyint      default 2                 not null comment '内容类型 0-学习/教程 1-实战/项目 2-未分类',
    abstract_text varchar(255) default ''                not null comment '摘要',
    article_type  varchar(16)  default ''                not null comment '文章类型 ORIGINAL/REPRINT/TRANSLATION',
    creation_statement varchar(128) default ''           not null comment '创作声明，逗号分隔 PERSONAL_VIEW/NETWORK_SOURCE/AI_ASSISTED',
    status        tinyint      default 0                 not null comment '文章状态 0-草稿、1待审核、2已发布、3作者撤回、-1删除',
    create_time   datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    first_published_at datetime null comment '首次公开时间',
    discovery_published_at datetime GENERATED ALWAYS AS (
        CASE WHEN YEAR(COALESCE(first_published_at, create_time)) > 0
             THEN COALESCE(first_published_at, create_time) END
    ) VIRTUAL,
    update_time   datetime     default CURRENT_TIMESTAMP not null comment '最后更新时间',
    unique key uk_article_workspace_draft (workspace_draft_id),
    key idx_article_status_time (status, create_time, id),
    key idx_article_discovery_publication (status, moderation_id, discovery_published_at, id),
    key idx_article_category_status_time (category, status, create_time, id),
    key idx_article_content_type_status_time (content_type, status, create_time, id),
    key idx_article_user_status_time (user_id, status, create_time, id),
    key idx_article_user_status_id (user_id, status, id)
)
    comment '文章表' row_format = DYNAMIC;

create table article_moderation
(
    id                 int auto_increment primary key,
    article_id         int not null,
    author_id          int not null,
    article_title      varchar(48) not null,
    article_updated_at datetime not null,
    reason             varchar(500) not null,
    operator_id        int not null,
    create_time        datetime not null,
    restored_by        int null,
    restored_at        datetime null,
    review_request     varchar(500) null,
    review_requested_at datetime null,
    review_approved    boolean null,
    review_reason      varchar(500) null,
    reviewer_id        int null,
    reviewed_at        datetime null,
    key idx_moderation_author_time (author_id, create_time, id),
    key idx_moderation_author_restore (author_id, restored_at, id),
    key idx_moderation_author_review (author_id, reviewed_at, id),
    key idx_moderation_article (article_id, id)
);

CREATE TABLE IF NOT EXISTS article_publication_approval (
    article_id int NOT NULL,
    draft_id int NOT NULL,
    user_id int NOT NULL,
    version_no int NOT NULL,
    approval_id char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    result_status varchar(32) NOT NULL,
    PRIMARY KEY (article_id, approval_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '工作台提交发布的审批回执';

CREATE TABLE IF NOT EXISTS article_moderation_revision (
    id                INT AUTO_INCREMENT PRIMARY KEY,
    moderation_id     INT NOT NULL,
    article_id        INT NOT NULL,
    author_id         INT NOT NULL,
    title             VARCHAR(48) NOT NULL,
    summary           VARCHAR(255) NOT NULL,
    content           LONGTEXT NOT NULL,
    content_format    VARCHAR(8) NOT NULL,
    submission_reason VARCHAR(500) NOT NULL,
    submitted_at      DATETIME NOT NULL,
    approved          BOOLEAN NULL,
    review_reason     VARCHAR(500) NULL,
    reviewer_id       INT NULL,
    reviewed_at       DATETIME NULL,
    KEY idx_moderation_revision_decision (moderation_id, id),
    KEY idx_moderation_revision_queue (reviewed_at, moderation_id),
    KEY idx_moderation_revision_author (author_id, reviewed_at, id)
);

create table author_tag
(
    id              int auto_increment primary key,
    name            varchar(32) collate utf8mb4_bin        not null comment '作者标签展示名称',
    normalized_name varchar(64)                            not null default '' comment '轻量规范化名称',
    creator_id      int                                    null comment '首个创建者',
    status          varchar(16)                            not null default 'ACTIVE' comment 'ACTIVE/DISABLED',
    create_time     datetime                               not null default CURRENT_TIMESTAMP,
    update_time     datetime                               not null default CURRENT_TIMESTAMP on update CURRENT_TIMESTAMP,
    unique key uk_author_tag_name (name),
    key idx_author_tag_normalized_name (normalized_name),
    key idx_author_tag_status (status)
) comment '作者标签表' row_format = DYNAMIC;

create table article_author_tag_rel
(
    id             int auto_increment primary key,
    article_id     int                                    not null comment '文章ID',
    author_tag_id  int                                    not null comment '作者标签ID',
    create_time    datetime                               not null default CURRENT_TIMESTAMP,
    unique key uk_article_author_tag (article_id, author_tag_id),
    key idx_article_author_tag_rel_tag_article (author_tag_id, article_id),
    constraint fk_article_author_tag_rel_article foreign key (article_id) references article(id) on delete cascade,
    constraint fk_article_author_tag_rel_tag foreign key (author_tag_id) references author_tag(id) on delete cascade
) comment '文章作者标签关联表' row_format = DYNAMIC;

create table system_tag
(
    id                int auto_increment primary key,
    name              varchar(32)                            not null comment '系统标签名称',
    code              varchar(64)                            not null comment '稳定编码',
    dimension         varchar(32)                            not null comment '标签维度',
    description       varchar(255)                           not null default '' comment '标签描述',
    status            varchar(16)                            not null default 'ACTIVE' comment 'ACTIVE/DISABLED',
    sort              int                                    not null default 0 comment '排序权重',
    recommend_weight  decimal(10, 2)                         not null default 1.00 comment '推荐权重',
    create_time       datetime                               not null default CURRENT_TIMESTAMP,
    update_time       datetime                               not null default CURRENT_TIMESTAMP on update CURRENT_TIMESTAMP,
    unique key uk_system_tag_code (code),
    key idx_system_tag_name_status (name, status),
    key idx_system_tag_dimension_status (dimension, status)
) comment '系统标签表' row_format = DYNAMIC;

CREATE TABLE IF NOT EXISTS article_reader_topic_follow
(
    user_id       INT      NOT NULL,
    system_tag_id INT      NOT NULL,
    create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, system_tag_id),
    KEY idx_reader_topic_follow_tag (system_tag_id),
    CONSTRAINT fk_reader_topic_follow_tag FOREIGN KEY (system_tag_id) REFERENCES system_tag(id) ON DELETE CASCADE
) COMMENT '读者主动关注的系统主题';

create table article_system_tag_rel
(
    id             int auto_increment primary key,
    article_id     int                                    not null comment '文章ID',
    system_tag_id  int                                    not null comment '系统标签ID',
    source         varchar(16)                            not null default 'RULE' comment 'RULE/VECTOR/ADMIN',
    confidence     decimal(10, 2)                         not null default 1.00 comment '置信度',
    create_time    datetime                               not null default CURRENT_TIMESTAMP,
    update_time    datetime                               not null default CURRENT_TIMESTAMP on update CURRENT_TIMESTAMP,
    unique key uk_article_system_tag (article_id, system_tag_id),
    key idx_article_system_tag_rel_tag_article (system_tag_id, article_id),
    key idx_article_system_tag_rel_article_source (article_id, source),
    constraint fk_article_system_tag_rel_article foreign key (article_id) references article(id) on delete cascade,
    constraint fk_article_system_tag_rel_tag foreign key (system_tag_id) references system_tag(id) on delete cascade
) comment '文章系统标签关联表' row_format = DYNAMIC;

create table author_tag_system_tag_map
(
    id             int auto_increment primary key,
    author_tag_id  int                                    not null comment '作者标签ID',
    system_tag_id  int                                    not null comment '系统标签ID',
    source         varchar(16)                            not null default 'RULE' comment 'RULE/VECTOR/ADMIN',
    confidence     decimal(10, 2)                         not null default 1.00 comment '置信度',
    status         varchar(16)                            not null default 'ACTIVE' comment 'ACTIVE/DISABLED',
    create_time    datetime                               not null default CURRENT_TIMESTAMP,
    update_time    datetime                               not null default CURRENT_TIMESTAMP on update CURRENT_TIMESTAMP,
    unique key uk_author_system_tag_map (author_tag_id, system_tag_id),
    key idx_author_system_tag_map_tag (system_tag_id),
    key idx_author_system_tag_map_status (status),
    constraint fk_author_system_tag_map_author foreign key (author_tag_id) references author_tag(id) on delete cascade,
    constraint fk_author_system_tag_map_system foreign key (system_tag_id) references system_tag(id) on delete cascade
) comment '作者标签与系统标签映射表' row_format = DYNAMIC;

insert into system_tag (name, code, dimension, description, sort, recommend_weight) values
('文化与艺术', 'TOPIC_CULTURE_ARTS', 'topic', '文学、美术、音乐、影视与文化评论', 100, 1.00),
('历史与社会', 'TOPIC_HISTORY_SOCIETY', 'topic', '历史、社会议题与公共生活', 110, 1.00),
('科学与自然', 'TOPIC_SCIENCE_NATURE', 'topic', '科学发现、自然世界与环境', 120, 1.00),
('教育与成长', 'TOPIC_EDUCATION_GROWTH', 'topic', '教育、学习与个人成长', 130, 1.00),
('生活方式', 'TOPIC_LIFESTYLE', 'topic', '日常生活、饮食、家居与兴趣', 140, 1.00),
('旅行与地方', 'TOPIC_TRAVEL_PLACES', 'topic', '旅行体验、地方文化与城市观察', 150, 1.00),
('商业与经济', 'TOPIC_BUSINESS_ECONOMY', 'topic', '商业、市场与经济观察', 160, 1.00),
('科技与数字生活', 'TOPIC_DIGITAL_LIFE', 'topic', '科技、计算与数字时代的生活', 170, 1.00),
('随笔', 'FORMAT_ESSAY', 'format', '个人见闻、经验或思考', 200, 1.00),
('评论', 'FORMAT_COMMENTARY', 'format', '围绕作品、事件或议题表达观点', 210, 1.00),
('访谈', 'FORMAT_INTERVIEW', 'format', '以访谈或对话为主体', 220, 1.00),
('指南', 'FORMAT_GUIDE', 'format', '提供步骤、方法或实用建议', 230, 1.00),
('日常生活', 'SCENE_EVERYDAY', 'scene', '用于日常生活的内容', 300, 1.00),
('工作与学习', 'SCENE_WORK_STUDY', 'scene', '用于工作或学习的内容', 310, 1.00),
('大众读者', 'AUDIENCE_GENERAL', 'audience', '适合不同背景的读者', 400, 1.00),
('专业读者', 'AUDIENCE_SPECIALIST', 'audience', '适合具有相关背景知识的读者', 410, 1.00),
('动手学习', 'READER_TASK_LEARN', 'reader_task', '在引导下完成练习，获得可验证的学习结果', 500, 1.00),
('完成操作', 'READER_TASK_DO', 'reader_task', '按步骤完成明确的操作目标，含前置条件与结果验证', 510, 1.00),
('排查故障', 'READER_TASK_TROUBLESHOOT', 'reader_task', '从异常现象出发，定位原因、处理并验证恢复', 520, 1.00),
('查阅参考', 'READER_TASK_REFERENCE', 'reader_task', '快速查找命令、参数、规则、适用范围或返回值', 530, 1.00),
('理解原理', 'READER_TASK_UNDERSTAND', 'reader_task', '理解概念、因果机制、设计依据或取舍', 540, 1.00);

create table article_info
(
    id          int auto_increment comment '主键id'
        primary key,
    user_id     int                                    not null comment '用户id',
    article_id  int                                    not null comment '文章id',
    user_name   varchar(48)  default ''                not null comment '作者昵称',
    title       varchar(255) default ''                not null comment '文章标题',
    content     longtext                               not null comment '内容',
    content_format varchar(8) default 'HTML'           not null,
    create_time datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    update_time datetime     default CURRENT_TIMESTAMP not null,
    constraint uk_article_info_article_id
        unique (article_id),
    constraint article_data_article_id_fk
        foreign key (article_id) references article (id)
)
    comment '文章详情表' row_format = DYNAMIC;

create table article_review_log
(
    id            bigint auto_increment primary key,
    article_id    int                                    not null comment '文章ID',
    reviewer_id   int                                    not null comment '审核人ID',
    reviewer_name varchar(48)  default ''                not null comment '审核人用户名快照',
    review_action varchar(16)                            not null comment '审核动作 APPROVE/REJECT',
    review_reason varchar(255) default ''                not null comment '审核原因/备注',
    batch_id      varchar(64)  default ''                null comment '批量审核批次号',
    create_time   datetime     default CURRENT_TIMESTAMP not null comment '审核时间',
    key idx_article_review_article_id (article_id),
    key idx_article_review_reviewer_id (reviewer_id)
)
    comment '文章审核日志表' row_format = DYNAMIC;

create table article_draft
(
    id                 int auto_increment primary key,
    user_id            int                                    not null comment '用户ID',
    source_session_id  int                                    null comment '来源会话ID',
    source_plan_version int                                   null comment '已确认的来源计划版本',
    title              varchar(255) default ''                not null comment '当前标题',
    summary            text                                   null comment '当前摘要',
    content            longtext                               null comment '当前正文',
    current_version_no int          default 1                 not null comment '当前版本号',
    status             varchar(16)  default 'DRAFT'           not null comment 'DRAFT/PUBLISHED/ABANDONED',
    create_time        datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    update_time        datetime     default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '更新时间',
    key idx_article_draft_user_id (user_id),
    key idx_article_draft_source_session_id (source_session_id),
    unique key uk_article_draft_source_plan (source_session_id, source_plan_version)
)
    comment '文章草稿表' row_format = DYNAMIC;

create table article_draft_version
(
    id          int auto_increment primary key,
    draft_id    int                                    not null comment '草稿ID',
    version_no  int                                    not null comment '版本号',
    base_version_no int                                 null comment '产生该候选内容时所使用的草稿版本',
    confirmation_id char(36) character set ascii collate ascii_bin null comment '作者确认 ID',
    source_type varchar(16)                            not null comment 'CREATE/OPTIMIZE/USER_EDIT/MCP_CREATE',
    instruction text                                   null comment '生成或优化指令',
    title       varchar(255) default ''                not null comment '标题',
    summary     text                                   null comment '摘要',
    content     longtext                               null comment '正文',
    adopted     tinyint      default 0                 not null comment '是否采用',
    create_time datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    unique key uk_article_draft_version (draft_id, version_no),
    unique key uk_draft_version_confirmation (draft_id, confirmation_id),
    key idx_article_draft_version_draft_id (draft_id)
)
    comment '文章草稿版本表' row_format = DYNAMIC;

CREATE TABLE IF NOT EXISTS article_draft_repair_run
(
    id                   bigint AUTO_INCREMENT PRIMARY KEY,
    draft_id             int NOT NULL,
    base_version_no      int NOT NULL,
    operation_id         char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_json           longtext NOT NULL,
    result_json          longtext NULL,
    candidate_version_no int NULL,
    UNIQUE KEY uk_draft_repair_operation (draft_id, operation_id)
) ENGINE = InnoDB COMMENT '定点修复运行快照和已提交结果';

CREATE TABLE IF NOT EXISTS article_book_edition
(
    id            char(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    user_id       int NOT NULL,
    manifest_json longtext NOT NULL,
    markdown      longtext NOT NULL,
    create_time   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '已冻结的书稿清单和 Markdown 导出';

CREATE TABLE IF NOT EXISTS article_draft_review
(
    id          bigint AUTO_INCREMENT PRIMARY KEY,
    draft_id    int NOT NULL,
    version_no  int NOT NULL,
    review_id   char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_json  longtext NOT NULL,
    report_json longtext NOT NULL,
    UNIQUE KEY uk_draft_review_version (draft_id, version_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '草稿版本当前登记的独立审稿依据';

CREATE TABLE IF NOT EXISTS article_home_recommendation_item
(
    recommendation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    article_id        INT NOT NULL,
    surface           VARCHAR(20) NOT NULL DEFAULT 'HOME',
    source_article_id INT NULL,
    explanation       VARCHAR(20) NOT NULL DEFAULT 'NONE',
    candidate_source  VARCHAR(20) NULL,
    page_no           INT NOT NULL,
    page_position     INT NOT NULL,
    returned_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    impression_at     DATETIME(3) NULL,
    clicked_at        DATETIME(3) NULL,
    qualified_read_at DATETIME(3) NULL,
    PRIMARY KEY (recommendation_id, article_id),
    KEY idx_home_recommendation_returned (returned_at),
    KEY idx_home_recommendation_article_returned (article_id, surface, returned_at),
    KEY idx_recommendation_surface_returned (surface, returned_at)
)
    COMMENT '首页推荐返回、可见曝光和点击归因';

CREATE TABLE IF NOT EXISTS article_reader_not_interested
(
    user_id     INT      NOT NULL,
    article_id  INT      NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, article_id),
    KEY idx_reader_not_interested_time (user_id, create_time, article_id),
    KEY idx_reader_not_interested_article (article_id),
    CONSTRAINT fk_reader_not_interested_article FOREIGN KEY (article_id) REFERENCES article(id) ON DELETE CASCADE
) COMMENT '读者的单篇文章不感兴趣反馈';

CREATE TABLE IF NOT EXISTS article_draft_review_approval
(
    draft_id    int NOT NULL,
    version_no  int NOT NULL,
    approval_id char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_id   char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (draft_id, version_no, approval_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '关联审批和已提交的审稿归档';

create table mcp_token
(
    id             int auto_increment primary key,
    user_id        int                                    not null comment '绑定用户ID',
    name           varchar(64)  default ''                not null comment 'token名称',
    token_hash     char(64)                               not null comment 'MCP token SHA-256 hash',
    scopes         varchar(255) default ''                not null comment '逗号分隔的权限，如 article:draft:create',
    status         varchar(16)  default 'ACTIVE'          not null comment 'ACTIVE/DISABLED',
    last_used_time datetime                               null comment '最后使用时间',
    create_time    datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    update_time    datetime     default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '更新时间',
    unique key uk_mcp_token_hash (token_hash),
    key idx_mcp_token_user_id (user_id)
)
    comment 'MCP访问令牌表' row_format = DYNAMIC;
