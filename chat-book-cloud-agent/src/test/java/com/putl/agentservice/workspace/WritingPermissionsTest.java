package com.putl.agentservice.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WritingPermissionsTest {
    @Test
    @SuppressWarnings("unchecked")
    void onlyExplicitAccountChangesPersistAndStaleRequestsFailClosed() {
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var stored = new HashMap<String, String>();
        when(values.get(anyString())).thenAnswer(call -> stored.get(call.getArgument(0)));
        doAnswer(call -> stored.put(call.getArgument(0), call.getArgument(1))).when(values).set(anyString(), anyString());
        var permissions = new WritingPermissions(redis);
        assertEquals("manual", permissions.current("8"));
        assertThrows(IllegalArgumentException.class, () -> permissions.verify("8", "full-access"));
        assertThrows(IllegalArgumentException.class, () -> permissions.select("8", "agent-review"));
        assertThrows(IllegalArgumentException.class, () -> permissions.select(null, "full-access"));
        assertThrows(IllegalArgumentException.class, () -> permissions.verify("8", ""));
        permissions.select("8", "full-access");
        assertEquals("full-access", new WritingPermissions(redis).verify("8", "full-access"));
        assertEquals("manual", permissions.verify("8", null));
        assertEquals("manual", permissions.current("9"));
        assertThrows(IllegalArgumentException.class, () -> permissions.verify("8", "manual"));
        permissions.select("8", "manual");
        assertThrows(IllegalArgumentException.class, () -> permissions.verify("8", "full-access"));
        assertEquals("manual", permissions.verify("8", "manual"));
        verify(values, times(2)).set(anyString(), anyString());
    }
}
