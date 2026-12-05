package com.putl.agentservice.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LegacyModelConfigurationReaderTest {
    @TempDir Path directory;
    private final SystemConfigRepository repository = mock(SystemConfigRepository.class);
    private final AgentModelProperties deployment = new AgentModelProperties();
    private LegacyModelConfigurationReader reader;
    private ConfigEncryption encryption;

    @BeforeEach
    void setup() throws Exception {
        Files.writeString(directory.resolve("test.key"), Base64.getEncoder().encodeToString(new byte[32]));
        encryption = new ConfigEncryption(directory.toString(), "test");
        reader = new LegacyModelConfigurationReader(deployment, repository, encryption, new ObjectMapper());
    }

    @Test
    void importedDatabaseCredentialsOverrideDeploymentEvenWhenClearedOrDisabled() {
        deployment.settings("openai").setApiKey("fixture-bootstrap-credential");
        assertTrue(reader.provider("openai").usable());
        String value = """
                {"enabled":false,"apiKey":null,
                 "models":{"chat":"writer","generate":"writer","optimize":"writer","notebook":"writer"}}
                """;
        when(repository.find("agent.ai.openai", "provider_settings"))
                .thenReturn(Optional.of(row("agent.ai.openai", "provider_settings", "JSON", value)));
        var stored = reader.provider("openai");
        assertFalse(stored.usable());
        assertNull(stored.settings().getApiKey());
        assertEquals("writer", stored.settings().getModel().getChat());
        assertEquals(2, stored.version());
    }

    @Test
    void importsTheStoredDefaultAndResolvesItsHistoricalAlias() {
        deployment.setProvider("deepseek");
        assertEquals("deepseek", reader.defaultProvider());
        when(repository.find("agent.ai", "default_provider"))
                .thenReturn(Optional.of(row("agent.ai", "default_provider", "STRING", "codex")));
        assertEquals("openai", reader.defaultProvider());
    }

    private SystemConfigRepository.Row row(String namespace, String name, String type, String value) {
        return new SystemConfigRepository.Row(2, type, encryption.encrypt(namespace, name, type, 2, value), "operator", null);
    }
}
