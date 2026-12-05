-- For databases that already have an Agent model directory.
START TRANSACTION;
INSERT IGNORE INTO agent_model_provider (id, adapter_code, display_name)
VALUES ('gemini', 'gemini', 'Gemini');
UPDATE agent_model_config_state SET revision = revision + 1 WHERE id = 1 AND ROW_COUNT() = 1;
COMMIT;
