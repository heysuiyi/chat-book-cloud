package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.configuration.SystemConfigRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class ModelManagementRevisions {
    private final ModelDirectoryRepository repository;
    private final SystemConfigRepository audit;

    ModelManagementRevisions(ModelDirectoryRepository repository, SystemConfigRepository audit) {
        this.repository = repository;
        this.audit = audit;
    }

    ModelDirectory.State lock(long expected) {
        var state = repository.lockState();
        if (state.revision() != expected) throw conflict("模型配置已变更，请刷新后重试");
        return state;
    }

    long publish(ModelDirectory.State state, boolean managed, String defaultProvider, String action, String actor) {
        long revision = state.revision() + 1;
        repository.publish(new ModelDirectory.State(revision, managed, defaultProvider));
        audit.audit("agent.ai.model-management", "directory", revision, action, actor);
        return revision;
    }

    long publish(ModelDirectory.State state, String action, String actor) {
        return publish(state, state.managed(), state.defaultProviderId(), action, actor);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
