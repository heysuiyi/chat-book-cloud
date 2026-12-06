package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.configuration.ConfigEncryption;
import com.putl.agentservice.configuration.SystemConfigRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.putl.agentservice.configuration.channel.ChannelCredentials.PROVIDER_DEFAULT;
import static com.putl.agentservice.configuration.channel.ChannelManagementCommands.ChannelEdit;
import static com.putl.agentservice.configuration.channel.ModelDirectory.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChannelEndpointTest {
    private static final String CUSTOM_URL = "https://gateway.example.com:8443/upstream";
    private static final String ALIAS_URL = "https://legacy.example.com/models";
    private static final String ALIAS = "legacy-gateway";
    private final SystemConfigRepository systemConfig = mock(SystemConfigRepository.class);
    private final ChannelCredentials credentials = credentials();

    @Test
    void resolvesEachAddressSourceForModelCalls() {
        assertEquals("https://api.deepseek.com",
                credentials.settings(channel(PROVIDER_DEFAULT, null), "deepseek", "test-key").getBaseUrl());
        assertEquals(ALIAS_URL, credentials.settings(channel(ALIAS, null), "deepseek", "test-key").getBaseUrl());
        assertEquals(CUSTOM_URL,
                credentials.settings(channel(PROVIDER_DEFAULT, CUSTOM_URL), "deepseek", "test-key").getBaseUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "//gateway.example.com", "ftp://gateway.example.com", "https://gateway.example.com:70000",
            "https://someone@gateway.example.com", "https://gateway.example.com?a=b", "https://gateway.example.com#part",
            "https://gateway.example.com/bad path"})
    void rejectsInvalidCustomAddresses(String address) {
        assertThrows(IllegalArgumentException.class, () -> credentials.endpoint("deepseek", PROVIDER_DEFAULT, address));
    }

    @Test
    void savesCustomUrlAndInvalidatesVerificationFromPreviousConnection() {
        var previous = channel(ALIAS, null);
        var repository = mock(ModelDirectoryRepository.class);
        var administration = administration(repository, previous);

        assertEquals(4, administration.editChannel(previous.id(), edit(null, CUSTOM_URL), "admin"));

        verify(repository).updateChannel(previous, previous.name(), PROVIDER_DEFAULT, CUSTOM_URL, false, 3);
        var earlier = new Binding(previous.id(), 1, "upstream-model", true, null, "CALL", 2L, Instant.now());
        var updated = new Channel(previous.id(), previous.providerId(), previous.code(), previous.name(), PROVIDER_DEFAULT,
                CUSTOM_URL, false, 3, true, null);
        assertFalse(earlier.verified(updated, Instant.now()));
    }

    @Test
    void clearsCustomUrlWhenSwitchingToTheProviderDefault() {
        var previous = channel(PROVIDER_DEFAULT, CUSTOM_URL);
        var repository = mock(ModelDirectoryRepository.class);
        var administration = administration(repository, previous);

        administration.editChannel(previous.id(), edit(PROVIDER_DEFAULT, null), "admin");

        verify(repository).updateChannel(previous, previous.name(), PROVIDER_DEFAULT, null, false, 3);
    }

    @Test
    void preservesExistingAliasAndVersionWhenEditingChannelName() {
        var previous = channel(ALIAS, null);
        var repository = mock(ModelDirectoryRepository.class);
        var administration = administration(repository, previous);

        administration.editChannel(previous.id(), new ChannelEdit(3, previous.providerId(), previous.code(),
                "Renamed", ALIAS, null, null, false), "admin");

        verify(repository).updateChannel(previous, "Renamed", ALIAS, null, false, 2);
    }

    private ChannelCredentials credentials() {
        var properties = new ChannelManagementProperties();
        properties.setEndpoints(Map.of(ALIAS, ALIAS_URL));
        return new ChannelCredentials(systemConfig, mock(ConfigEncryption.class), new AgentModelProperties(), properties);
    }

    private ChannelAdministration administration(ModelDirectoryRepository repository, Channel channel) {
        var state = new State(3, true, "deepseek");
        when(repository.lockState()).thenReturn(state);
        when(repository.load()).thenReturn(new ModelDirectory(state, List.of(new Provider("deepseek", "deepseek", "DeepSeek", true)),
                List.of(channel), List.of(), List.of(), List.of(), List.of()));
        return new ChannelAdministration(repository, credentials, new ModelManagementRevisions(repository, systemConfig));
    }

    private static Channel channel(String reference, String address) {
        return new Channel(1, "deepseek", "primary", "Primary", reference, address, false, 2, true, null);
    }

    private static ChannelEdit edit(String reference, String address) {
        return new ChannelEdit(3, "deepseek", "primary", "Primary", reference, address, null, false);
    }
}
