-- MySQL 8 / InnoDB。仅在 Agent 库执行。原会话的文章、工作稿、消息、计划不变。
USE chat_book_agent;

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

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'agent_session' AND column_name = 'workspace_id'
), 'SELECT 1', 'ALTER TABLE agent_session
    ADD COLUMN workspace_id INT NULL COMMENT ''用户选择的工作区，空表示未分组'',
    ADD KEY idx_session_folder (user_id, workspace_id, update_time, id),
    ADD CONSTRAINT fk_session_workspace FOREIGN KEY (workspace_id) REFERENCES agent_workspace(id) ON DELETE SET NULL');
PREPARE migrate_workspaces FROM @ddl;
EXECUTE migrate_workspaces;
DEALLOCATE PREPARE migrate_workspaces;
