package com.putl.agentservice.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ManagedModelConfigurationTest {
    @TempDir Path directory;
    private final SystemConfigRepository repository = mock(SystemConfigRepository.class);
    private final ModelConfigurationCache cache = mock(ModelConfigurationCache.class);
    private final AgentModelProperties deployment = new AgentModelProperties();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void clearsManagedCredentialWithoutFallingBackAndKeepsAuditFreeOfSecrets() throws Exception {
        deployment.settings("openai").setApiKey("fixture-bootstrap-credential");
        var saved = new AtomicReference<SystemConfigRepository.Row>();
        when(repository.find("agent.ai.openai", "provider_settings")).thenAnswer(call -> Optional.ofNullable(saved.get()));
        when(repository.save(eq("agent.ai.openai"), eq("provider_settings"), eq(0L), any()))
                .thenAnswer(call -> { saved.set(call.getArgument(3)); return true; });
        var service = service();
        var request = new ManagedModelConfiguration.ProviderUpdate(0L, true,
                new AgentModelProperties.Model("fixture-model"), java.util.List.of("fixture-extra"), null, true);
        assertTrue(service.provider("openai").usable());

        var display = service.saveProvider("openai", request, "operator");
        assertFalse(display.configured());
        assertFalse(service.provider("openai").usable());
        assertEquals(1L, saved.get().version());
        assertFalse(json.writeValueAsString(display).contains("fixture-bootstrap-credential"));
        verify(repository).audit("agent.ai.openai", "provider_settings", 1L, "KEY_CLEARED", "operator");
        assertThrows(ResponseStatusException.class, () -> service.saveProvider("openai", request, "operator"));
        verifyNoInteractions(cache);
    }

    @Test
    void onlyPublishesTheDefaultCacheAfterCommit() throws Exception {
        when(repository.find(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.save(eq("agent.ai"), eq("default_provider"), eq(0L), any())).thenReturn(true);
        var service = service();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.saveDefault(new ManagedModelConfiguration.DefaultUpdate("deepseek", 0L), "operator");
            verifyNoInteractions(cache);

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(cache).put(eq("default-provider"), eq(1L), anyString(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private ManagedModelConfiguration service() throws Exception {
        Files.writeString(directory.resolve("test.key"), Base64.getEncoder().encodeToString(new byte[32]));
        return new ManagedModelConfiguration(deployment, repository,
                new ConfigEncryption(directory.toString(), "test"), cache, json);
    }
}
