-- Apply after migrate-agent-model-management.sql on an existing database.
ALTER TABLE agent_model_channel
    ADD COLUMN base_url VARCHAR(2048) NULL AFTER endpoint_ref;
