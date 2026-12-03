package com.putl.agentservice.configuration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class ConfigEncryptionTest {
    @TempDir Path keyDirectory;

    @Test
    void bindsEveryWriteToItsRowAndSupportsOldKeysAfterRotation() throws Exception {
        writeKey("v1");
        writeKey("v2");
        var first = new ConfigEncryption(keyDirectory.toString(), "v1");
        var current = new ConfigEncryption(keyDirectory.toString(), "v2");
        var old = first.encrypt("agent.ai.openai", "provider_settings", "JSON", 4, "synthetic-value");
        var next = current.encrypt("agent.ai.openai", "provider_settings", "JSON", 5, "synthetic-value");
        var same = current.encrypt("agent.ai.openai", "provider_settings", "JSON", 5, "synthetic-value");

        assertEquals("synthetic-value", current.decrypt("agent.ai.openai", "provider_settings", "JSON", 4, old));
        assertEquals("v2", next.keyId());
        assertFalse(Arrays.equals(next.nonce(), same.nonce()));
        assertThrows(IllegalStateException.class, () -> current.decrypt("agent.ai.minimax", "provider_settings", "JSON", 4, old));
        assertThrows(IllegalStateException.class, () -> current.decrypt("agent.ai.openai", "provider_settings", "JSON", 5, old));
        old.ciphertext()[0] ^= 1;
        assertThrows(IllegalStateException.class, () -> current.decrypt("agent.ai.openai", "provider_settings", "JSON", 4, old));
    }

    private void writeKey(String id) throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        Files.writeString(keyDirectory.resolve(id + ".key"), Base64.getEncoder().encodeToString(key));
    }
}
