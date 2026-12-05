SET NAMES utf8mb4;

create database chat_book_agent;

use chat_book_agent;

CREATE TABLE IF NOT EXISTS agent_first_draft_section (
    session_id       INT NOT NULL,
    plan_version     INT NOT NULL,
    rule_version     VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    section_position INT NOT NULL,
    section_title    TEXT NOT NULL,
    section_summary  TEXT NULL,
    markdown         LONGTEXT NOT NULL,
    PRIMARY KEY (session_id, plan_version, rule_version, section_position)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '按节首稿的已完成产物';

CREATE TABLE IF NOT EXISTS system_config (
    namespace VARCHAR(80) NOT NULL,
    config_key VARCHAR(80) NOT NULL,
    value_type VARCHAR(16) NOT NULL,
    encrypted_value BLOB NOT NULL,
    nonce BINARY(12) NOT NULL,
    key_id VARCHAR(64) NOT NULL,
    crypto_version INT NOT NULL,
    version BIGINT NOT NULL,
    updated_by VARCHAR(64) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (namespace, config_key)
);

CREATE TABLE IF NOT EXISTS system_config_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    namespace VARCHAR(80) NOT NULL,
    config_key VARCHAR(80) NOT NULL,
    version BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    updated_by VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_system_config_audit_version (namespace, config_key, version)
);


create table agent_session
(
    id                int auto_increment primary key,
    user_id           int                                    not null comment '用户ID',
    scene_type        varchar(16)                            not null comment 'DISCUSS/LEARN/DRAFT/EDIT',
    target_article_id int                                    null comment '关联文章ID',
    target_draft_id   int                                    null comment '关联草稿ID',
    title             varchar(255) default ''                not null comment '会话标题',
    status            varchar(16) default 'ACTIVE'           not null comment 'ACTIVE/FINISHED',
    notebook_mode     varchar(16) default 'CHAT'             not null comment 'CHAT/WRITING',
    plan_version      int         default 0                  not null comment '计划书版本，0 表示暂无计划',
    writing_plan      longtext                               null comment '当前计划书 JSON，写作状态下冻结',
    notebook_summary  longtext                               null comment '共享工作记忆 JSON',
    model             varchar(64) default ''                 not null comment '模型名',
    prompt_version    varchar(64) default 'v1'               not null comment 'Prompt版本',
    create_time       datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    update_time       datetime     default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '更新时间',
    key idx_user_id (user_id),
    key idx_target_draft_id (target_draft_id)
)
    comment '文章 Agent 会话表' row_format = DYNAMIC;

create table agent_message
(
    id           int auto_increment primary key,
    session_id   int                                    not null comment '会话ID',
    role         varchar(16)                            not null comment 'USER/ASSISTANT/SYSTEM',
    message_type varchar(32)  default 'text'            not null comment '消息类型：text/interactive_form',
    content      longtext                               not null comment '消息内容',
    payload      longtext                               null comment '结构化消息载荷 JSON',
    token_input  int          default 0                 null comment '输入token',
    token_output int          default 0                 null comment '输出token',
    latency_ms   int          default 0                 null comment '耗时毫秒',
    create_time  datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    key idx_session_id_id (session_id, id)
)
    comment '文章 Agent 消息表' row_format = DYNAMIC;

CREATE TABLE IF NOT EXISTS agent_plan_document (
    session_id int NOT NULL,
    version int NOT NULL,
    markdown longtext NOT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (session_id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
