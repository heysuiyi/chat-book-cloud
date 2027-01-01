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


CREATE TABLE IF NOT EXISTS agent_workspace (
    id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    title VARCHAR(48) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_workspace_owner (user_id, update_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '用户创建的创作工作区';

CREATE TABLE IF NOT EXISTS agent_workspace_article (
    workspace_id INT NOT NULL,
    article_id INT NOT NULL,
    PRIMARY KEY (workspace_id, article_id),
    CONSTRAINT fk_workspace_article_workspace FOREIGN KEY (workspace_id) REFERENCES agent_workspace(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '显式添加到工作区的文章引用';

create table agent_session
(
    id                int auto_increment primary key,
    user_id           int                                    not null comment '用户ID',
    workspace_id      int                                    null comment '用户选择的工作区，空表示未分组',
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
    key idx_session_folder (user_id, workspace_id, update_time, id),
    constraint fk_session_workspace foreign key (workspace_id) references agent_workspace(id) on delete set null,
    key idx_session_workspace (user_id, target_article_id, update_time, id),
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
    archived_by VARCHAR(64) NULL,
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

CREATE TABLE IF NOT EXISTS agent_plan_approval (
    session_id int NOT NULL,
    approval_id char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    base_version int NOT NULL,
    result_version int NOT NULL,
    PRIMARY KEY (session_id, approval_id),
    FOREIGN KEY (session_id, result_version) REFERENCES agent_plan_document(session_id, version) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_provider (
    id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    adapter_code VARCHAR(32) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_channel (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(120) NOT NULL,
    endpoint_ref VARCHAR(64) NOT NULL,
    base_url VARCHAR(2048) NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 1,
    connection_version BIGINT NOT NULL DEFAULT 1,
    legacy_source_version BIGINT NULL,
    UNIQUE KEY uk_agent_channel_code (provider_id, code),
    FOREIGN KEY (provider_id) REFERENCES agent_model_provider(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    model_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    context_window_tokens INT NULL,
    preferred_channel_id BIGINT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 1,
    UNIQUE KEY uk_agent_model_key (provider_id, model_key),
    FOREIGN KEY (provider_id) REFERENCES agent_model_provider(id),
    FOREIGN KEY (preferred_channel_id) REFERENCES agent_model_channel(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_channel_binding (
    channel_id BIGINT NOT NULL,
    model_id BIGINT NOT NULL,
    upstream_model_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    metadata JSON NULL,
    verification VARCHAR(16) NULL,
    verified_connection_version BIGINT NULL,
    verified_at TIMESTAMP(6) NULL,
    PRIMARY KEY (channel_id, model_id),
    FOREIGN KEY (channel_id) REFERENCES agent_model_channel(id),
    FOREIGN KEY (model_id) REFERENCES agent_model(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_upstream_context_window (
    channel_id BIGINT NOT NULL,
    upstream_model_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    context_window_tokens INT NULL,
    PRIMARY KEY (channel_id, upstream_model_id),
    FOREIGN KEY (channel_id) REFERENCES agent_model_channel(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_channel_discovery (
    channel_id BIGINT PRIMARY KEY,
    connection_version BIGINT NOT NULL,
    models JSON NULL,
    last_success_at TIMESTAMP(6) NULL,
    last_attempt_at TIMESTAMP(6) NOT NULL,
    last_error VARCHAR(255) NULL,
    FOREIGN KEY (channel_id) REFERENCES agent_model_channel(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_task_default (
    provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    task_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    model_id BIGINT NOT NULL,
    PRIMARY KEY (provider_id, task_code),
    FOREIGN KEY (provider_id) REFERENCES agent_model_provider(id),
    FOREIGN KEY (model_id) REFERENCES agent_model(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_config_state (
    id TINYINT PRIMARY KEY,
    default_provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    managed BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (default_provider_id) REFERENCES agent_model_provider(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO agent_model_provider (id, adapter_code, display_name) VALUES
    ('minimax', 'minimax', 'MiniMax'), ('deepseek', 'deepseek', 'DeepSeek'),
    ('openai', 'openai', 'OpenAI'), ('anthropic', 'anthropic', 'Anthropic'), ('gemini', 'gemini', 'Gemini');
INSERT IGNORE INTO agent_model_config_state (id) VALUES (1);

CREATE TABLE IF NOT EXISTS agent_session_branch (
    session_id INT NOT NULL PRIMARY KEY,
    source_session_id INT NOT NULL,
    anchor_message_id INT NOT NULL,
    user_id INT NOT NULL,
    request_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    UNIQUE KEY uk_agent_branch_request (user_id, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_harness_conversation (
    session_id INT NOT NULL PRIMARY KEY,
    version BIGINT NOT NULL,
    snapshot LONGTEXT NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Harness 私有会话快照与审批恢复点';

CREATE TABLE IF NOT EXISTS agent_conversation_turn (
    session_id INT NOT NULL,
    request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    edit_message_id INT NULL,
    active TINYINT NOT NULL,
    writer_id CHAR(36) CHARACTER SET ascii NULL,
    lease_until DATETIME NULL,
    PRIMARY KEY (session_id, request_id),
    KEY idx_agent_turn_active (session_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
