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
