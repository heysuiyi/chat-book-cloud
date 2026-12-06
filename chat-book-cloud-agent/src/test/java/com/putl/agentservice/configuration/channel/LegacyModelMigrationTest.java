package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.configuration.LegacyModelConfigurationReader;
import com.putl.agentservice.configuration.SystemConfigRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LegacyModelMigrationTest {
    @Test
    void importsEffectiveSettingsWithoutRevivingDisabledOrClearedChannels() {
        var legacy = mock(LegacyModelConfigurationReader.class);
        when(legacy.provider("minimax")).thenReturn(source(2, false, "disabled-credential"));
        when(legacy.provider("deepseek")).thenReturn(source(0, true, "deployment-credential"));
        when(legacy.provider("openai")).thenReturn(source(8, true, null));
        when(legacy.provider("anthropic")).thenReturn(source(0, true, null));
        when(legacy.defaultProvider()).thenReturn("deepseek");

        var repository = mock(ModelDirectoryRepository.class);
        var credentials = mock(ChannelCredentials.class);
        var audit = mock(SystemConfigRepository.class);
        var state = new AtomicReference<>(new ModelDirectory.State(0, false, null));
        var channels = new ArrayList<ModelDirectory.Channel>();
        var modelIds = new AtomicLong(100);
        when(repository.lockState()).thenAnswer(call -> state.get());
        when(repository.load()).thenAnswer(call ->
                new ModelDirectory(state.get(), List.of(), List.copyOf(channels), List.of(), List.of(), List.of(), List.of()));
        when(repository.insertModel(anyString(), anyString(), anyString(), anyLong(), anyBoolean()))
                .thenAnswer(call -> modelIds.incrementAndGet());
        doAnswer(call -> {
            channels.add(new ModelDirectory.Channel(channels.size() + 1, call.getArgument(0), call.getArgument(1),
                    call.getArgument(2), call.getArgument(3), call.getArgument(4), call.getArgument(5), 1, false,
                    call.getArgument(6)));
            return null;
        }).when(repository).insertChannel(anyString(), anyString(), anyString(), anyString(), isNull(), anyBoolean(), anyLong());
        doAnswer(call -> {
            state.set(call.getArgument(0));
            return null;
        }).when(repository).publish(any());
        var migration = new LegacyModelMigration(legacy, repository, credentials, new ModelManagementRevisions(repository, audit));

        assertEquals(1, migration.importLegacy(0, "admin"));
        assertEquals("deepseek", state.get().defaultProviderId());
        assertFalse(state.get().managed());
        assertFalse(channels.get(0).enabled());
        assertTrue(channels.get(1).enabled());
        assertFalse(channels.get(2).enabled());
        verify(credentials).save(1, "disabled-credential", false, "admin");
        verify(credentials).save(2, "deployment-credential", false, "admin");
        verifyNoMoreInteractions(credentials);
        verify(repository).saveDefault("deepseek", "chat", 102);

        assertEquals(1, migration.importLegacy(1, "admin"));
        assertEquals(4, channels.size());
        verify(audit, times(1)).audit("agent.ai.model-management", "directory", 1, "LEGACY_IMPORTED", "admin");
    }

    private LegacyModelConfigurationReader.ProviderSnapshot source(long version, boolean enabled, String key) {
        var settings = new AgentModelProperties.Provider("https://example.invalid", "fixture-model");
        settings.setApiKey(key);
        return new LegacyModelConfigurationReader.ProviderSnapshot(version, enabled, settings, List.of());
    }
}
