package com.putl.agentservice.configuration.channel;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static com.putl.agentservice.configuration.channel.ModelManagementRevisions.conflict;

/** Shares the directory write lock so legacy edits cannot race with import or activation. */
@Component
@ConditionalOnProperty(name = "agent.model-management.enabled", havingValue = "true")
public class LegacyConfigurationWrites {
    private final ModelDirectoryRepository repository;

    LegacyConfigurationWrites(ModelDirectoryRepository repository) {
        this.repository = repository;
    }

    public void requireWritable() {
        var state = repository.lockState();
        if (state.managed() || repository.hasLegacyImport()) {
            throw conflict("旧配置已导入，请在渠道管理中修改配置");
        }
    }
}
