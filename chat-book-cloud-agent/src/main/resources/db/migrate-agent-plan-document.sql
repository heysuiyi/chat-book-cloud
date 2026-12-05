CREATE TABLE IF NOT EXISTS agent_plan_document (
    session_id int NOT NULL,
    version int NOT NULL,
    markdown longtext NOT NULL,
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (session_id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
