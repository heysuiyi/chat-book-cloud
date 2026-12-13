package com.putl.agentservice.api;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.concurrent.RejectedExecutionException;

import static com.putl.agentservice.client.engine.dispatch.ModelDispatchException.Code.MODEL_QUEUE_FULL;
import static com.putl.agentservice.client.engine.stream.DistributedRunCancellation.Kind.CHAT;
import static com.putl.agentservice.client.engine.stream.DistributedRunCancellation.Kind.DRAFT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class ActiveStreamsTest {
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final DistributedRunCancellation remote = mock(DistributedRunCancellation.class);
    private final ActiveStreams streams = new ActiveStreams(queue::add, remote);

    @Test
    void stoppingChatCannotCancelADraftOrAnotherUser() {
        var chat = streams.chat("a", 7, "1", false);
        var draft = streams.draft("a", 7, "1", true);
        var other = streams.chat("b", 7, "1", false);

        assertTrue(streams.stop(CHAT, "a", 7, "1"));
        assertTrue(chat.isCancelled());
        assertTrue(streams.isCurrent(draft));
        assertTrue(streams.isCurrent(other));
        assertFalse(draft.isCancelled());
        assertFalse(other.isCancelled());
        assertNull(streams.draft("a", 7, "2", true));
    }

    @Test
    void aLateCompletionOrStopDoesNotReleaseTheReplacement() {
        var previous = streams.chat("a", 7, "1", false);
        streams.submit(previous, () -> {}, error -> fail(error));
        assertNull(streams.chat("a", 7, "1", false));
        var replacement = streams.chat("a", 7, "2", false);
        assertTrue(previous.isCancelled());

        queue.remove().run();
        streams.stop(CHAT, "a", 7, "1");

        assertTrue(streams.isCurrent(replacement));
        assertFalse(replacement.isCancelled());
        assertThrows(IllegalStateException.class, () -> streams.chat("a", 7, "edit", true));
    }

    @Test
    void anEditIsExclusiveUntilTheWorkerExits() {
        var edit = streams.chat("a", 7, "edit", true);
        assertThrows(IllegalStateException.class, () -> streams.chat("a", 7, "2", false));
        streams.submit(edit, () -> { throw new IllegalStateException("failed"); }, error -> fail(error));
        assertThrows(IllegalStateException.class, queue.remove()::run);
        assertFalse(streams.isCurrent(edit));
        assertNotNull(streams.chat("a", 7, "2", false));
    }

    @Test
    void rejectedWorkReleasesTheSlotEvenIfReportingFails() {
        var full = new ActiveStreams(work -> { throw new RejectedExecutionException(); }, remote);
        var draft = full.draft("a", 7, "1", true);
        assertThrows(IllegalStateException.class, () -> full.submit(draft, () -> fail("unexpected work"), error -> {
            assertEquals(MODEL_QUEUE_FULL, error.code());
            assertTrue(full.isCurrent(draft));
            throw new IllegalStateException("disconnected");
        }));
        assertNotNull(full.draft("a", 7, "2", true));
    }

    @Test
    void remoteFailureStillAllowsStoppingALocalRequest() {
        doThrow(new ModelDispatchException(MODEL_QUEUE_FULL)).when(remote).stop(any(), any(), any(), any());
        var draft = streams.draft("a", 7, "1", true);
        assertFalse(streams.stop(DRAFT, "a", 7, "stale"));
        assertTrue(streams.stop(DRAFT, "a", 7, "1"));
        assertTrue(draft.isCancelled());
    }
}
