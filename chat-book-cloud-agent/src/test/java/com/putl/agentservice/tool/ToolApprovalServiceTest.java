package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.tool.ToolApprovalService.Approval;
import com.putl.agentservice.tool.ToolApprovalService.Status;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolApprovalServiceTest {
    private static final String USER = "8";
    private static final int SESSION = 12;
    private static final String ID = "514c2f80-4436-4ebc-9bfb-7b07fe8b9d99";
    private static final String KEY = "chatbook:tool-approval:v1:" + USER + ":" + ID;
    private static final Map<String, Integer> RESULT = Map.of("version", 5);

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ToolApprovalService approvals = new ToolApprovalService(redis, mock(DistributedRunCancellation.class));
    private String stored;
    private ReceiptWrite receiptWrite = ReceiptWrite.SUCCESS;

    @BeforeEach
    void mockAtomicRedisTransitions() {
        stored = JsonUtil.toJsonString(new Approval(WritingTool.REVISE_DRAFT.id(), SESSION, 4, null, Status.APPROVED));
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenAnswer(call -> stored);
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(KEY)), anyString(), anyString()))
                .thenAnswer(call -> {
                    String expected = call.getArgument(2);
                    String next = call.getArgument(3);
                    if (!Objects.equals(stored, expected)) return 0L;
                    if (JsonUtil.parseObject(next, Approval.class).status() == Status.COMPLETED) {
                        if (receiptWrite == ReceiptWrite.REJECTED) return 0L;
                        if (receiptWrite == ReceiptWrite.EXPIRED) {
                            stored = null;
                            return 0L;
                        }
                        if (receiptWrite == ReceiptWrite.FAILED) throw new IllegalStateException("Redis write failed");
                    }
                    stored = next;
                    if (receiptWrite == ReceiptWrite.RESPONSE_LOST
                            && JsonUtil.parseObject(next, Approval.class).status() == Status.COMPLETED) {
                        throw new IllegalStateException("Redis response lost");
                    }
                    return 1L;
                });
    }

    @ParameterizedTest
    @EnumSource(value = ReceiptWrite.class, names = {"FAILED", "REJECTED", "EXPIRED"})
    void doesNotReopenAnActionWhoseReceiptCannotBeSaved(ReceiptWrite failure) {
        receiptWrite = failure;
        var calls = new AtomicInteger();

        var error = assertThrows(IllegalStateException.class, () -> approvals.executeOnce(USER, SESSION, ID, approved -> {
            calls.incrementAndGet();
            return RESULT;
        }));
        assertTrue(error.getMessage().contains("回执暂未确认"));
        if (failure == ReceiptWrite.EXPIRED) {
            assertThrows(IllegalArgumentException.class, () -> approvals.read(USER, SESSION, ID));
        } else {
            assertEquals(Status.RUNNING, approvals.read(USER, SESSION, ID).status());
        }

        assertThrows(IllegalArgumentException.class, () -> approvals.executeOnce(USER, SESSION, ID, approved -> {
            calls.incrementAndGet();
            return RESULT;
        }));
        assertEquals(1, calls.get());
    }

    @Test
    void replaysAStoredReceiptWhenTheOriginalWriteResponseWasLost() {
        receiptWrite = ReceiptWrite.RESPONSE_LOST;
        assertThrows(IllegalStateException.class, () -> approvals.executeOnce(USER, SESSION, ID, approved -> RESULT));

        var replayed = approvals.executeOnce(USER, SESSION, ID, approved -> {
            throw new AssertionError("A completed approval must not execute again");
        });

        assertEquals(5, replayed.path("version").asInt());
        assertEquals(Status.COMPLETED, approvals.read(USER, SESSION, ID).status());
    }

    @Test
    void releasesExecutionForRetryWhenTheActionThrows() {
        var failure = new IllegalArgumentException("资源暂未就绪");
        assertSame(failure, assertThrows(IllegalArgumentException.class,
                () -> approvals.executeOnce(USER, SESSION, ID, approved -> { throw failure; })));
        assertEquals(Status.APPROVED, approvals.read(USER, SESSION, ID).status());

        assertEquals(5, approvals.executeOnce(USER, SESSION, ID, approved -> RESULT).path("version").asInt());
        assertEquals(Status.COMPLETED, approvals.read(USER, SESSION, ID).status());
    }

    private enum ReceiptWrite {
        SUCCESS, FAILED, REJECTED, EXPIRED, RESPONSE_LOST
    }
}
