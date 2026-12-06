-- Apply after migrate-agent-model-context-window.sql on an existing database.
CREATE TABLE IF NOT EXISTS agent_upstream_context_window (
    channel_id BIGINT NOT NULL,
    upstream_model_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    context_window_tokens INT NULL,
    PRIMARY KEY (channel_id, upstream_model_id),
    FOREIGN KEY (channel_id) REFERENCES agent_model_channel(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Preserve model-level edits on their previous preferred routes. Shared routes
-- inherit the smallest edited window. A saved NULL prevents reimport after reset.
INSERT IGNORE INTO agent_upstream_context_window (channel_id, upstream_model_id, context_window_tokens)
SELECT b.channel_id, b.upstream_model_id, MIN(m.context_window_tokens)
FROM agent_model m
JOIN agent_model_channel_binding b ON b.model_id=m.id AND b.channel_id=m.preferred_channel_id
WHERE m.context_window_tokens IS NOT NULL
GROUP BY b.channel_id, b.upstream_model_id;
