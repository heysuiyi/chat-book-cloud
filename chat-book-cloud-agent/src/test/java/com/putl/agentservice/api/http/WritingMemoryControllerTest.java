package com.putl.agentservice.api.http;

import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.notebook.WritingPlanService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import java.util.HashMap;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.putl.agentservice.api.http.WritingMemoryController.Style.*;
import com.putl.agentservice.api.http.WritingMemoryController.Update;

class WritingMemoryControllerTest {
    @AfterEach void clearIdentity() { UserContext.remove(); }

    @Test void scopesWritesReadsAndDeletionToAuthenticatedAuthorAcrossOwnedSessions() {
        var sessions = mock(AgentSessionMapper.class);
        when(sessions.selectById(10)).thenReturn(AgentSessionDO.builder().userId(1).build());
        when(sessions.selectById(11)).thenReturn(AgentSessionDO.builder().userId(1).build());
        when(sessions.selectById(20)).thenReturn(AgentSessionDO.builder().userId(2).build());
        var redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        var data = new HashMap<String,String>();
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(c -> data.get((String)c.getArgument(0)));
        doAnswer(c -> data.put(c.getArgument(0), c.getArgument(1))).when(values).set(anyString(), anyString());
        when(redis.delete(anyString())).thenAnswer(c -> data.remove((String)c.getArgument(0)) != null);
        var memory = new WritingMemoryController(new WritingPlanService(sessions), redis);
        assertThrows(IllegalArgumentException.class, () -> memory.read(10));
        UserContext.setUser(UserInfo.builder().userId("1").build());
        memory.update(new Update(10, CONCISE));
        assertEquals(CONCISE, memory.read(11).getBody().getData().style());
        UserContext.setUser(UserInfo.builder().userId("2").build());
        assertNull(memory.read(20).getBody().getData().style());
        assertThrows(IllegalArgumentException.class, () -> memory.read(10));
        assertThrows(IllegalArgumentException.class, () -> memory.update(new Update(10, STEP_BY_STEP)));
        assertThrows(IllegalArgumentException.class, () -> memory.delete(10));
        memory.update(new Update(20, STEP_BY_STEP));
        UserContext.setUser(UserInfo.builder().userId("1").build());
        memory.update(new Update(11, EXAMPLES_FIRST));
        assertEquals(EXAMPLES_FIRST, memory.read(10).getBody().getData().style());
        memory.delete(11);
        assertNull(memory.read(10).getBody().getData().style());
        UserContext.setUser(UserInfo.builder().userId("2").build());
        assertEquals(STEP_BY_STEP, memory.read(20).getBody().getData().style());
    }
}
