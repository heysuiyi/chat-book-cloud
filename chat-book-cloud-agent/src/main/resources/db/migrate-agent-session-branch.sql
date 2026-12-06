CREATE TABLE IF NOT EXISTS agent_session_branch (
    session_id INT NOT NULL PRIMARY KEY,
    source_session_id INT NOT NULL,
    anchor_message_id INT NOT NULL,
    user_id INT NOT NULL,
    request_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    UNIQUE KEY uk_agent_branch_request (user_id, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
