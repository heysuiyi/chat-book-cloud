package com.putl.agentservice.chat;

import com.putl.agentservice.model.vo.AiInvocationResult;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

@Slf4j
final class ChatMetrics {
    final Reads preflight = new Reads();
    final Reads modelRead = new Reads();
    final Reads proposal = new Reads();
    final Reads toolResult = new Reads();
    boolean reusedReceipt;
    boolean reusedPreflight;
    int modelCalls;
    String previewMode;
    private final long start = System.nanoTime();
    private int deltaCount;
    private int previewChars;
    private Long firstDelta;
    private long lastDelta;

    void delta(int length) {
        lastDelta = elapsedMillis();
        if (++deltaCount == 1) firstDelta = lastDelta;
        previewChars = length;
    }

    long elapsedMillis() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    void completed(int session, ChatProgress.Answer answer, AiInvocationResult<?> reply, boolean summarized) {
        long turnMillis = elapsedMillis();
        // 服务端最后一次正文增量至完成的间隔，含后续工具、记事本和持久化耗时。
        Long afterLastDelta = deltaCount == 0 ? null : turnMillis - lastDelta;
        var details = new LinkedHashMap<String, Object>();
        var total = new Reads();
        for (var read : new Reads[]{preflight, modelRead, proposal, toolResult}) {
            total.calls += read.calls;
            total.nanos += read.nanos;
        }
        details.putAll(total.details());
        details.put("preflight", preflight.details());
        details.put("preflightReusedToolResult", reusedReceipt);
        details.put("modelRead", modelRead.details());
        details.put("modelReadReusedPreflight", reusedPreflight);
        details.put("proposal", proposal.details());
        details.put("toolResult", toolResult.details());
        log.info("Agent chat stream completed. sessionId={}, previewMode={}, deltaCount={}, firstDeltaLatencyMs={}, "
                        + "completionLatencyMs={}, previewChars={}, previewMismatch={}, previewFallbackApplied={}, "
                        + "messageType={}, model={}, inputTokens={}, outputTokens={}, chatModelCalls={}, notebookSummaryCalls={}, "
                        + "draftReadCalls={}, draftReadLatencyMs={}, turnLatencyMs={}, afterLastDeltaMs={}, articleDraftDetails={}",
                session, previewMode, deltaCount, firstDelta, reply.getLatencyMs(), previewChars, answer.mismatch(),
                answer.fallback(), answer.type(), reply.getModel(), reply.getTokenInput(), reply.getTokenOutput(),
                modelCalls, summarized ? 1 : 0, modelRead.calls, modelRead.latency(), turnMillis, afterLastDelta, details);
    }

    static final class Reads implements LongConsumer {
        private int calls;
        private long nanos;

        @Override
        public void accept(long elapsed) {
            calls++;
            nanos += elapsed;
        }

        private Long latency() {
            return calls == 0 ? null : TimeUnit.NANOSECONDS.toMillis(nanos);
        }

        private Map<String, Object> details() {
            var details = new LinkedHashMap<String, Object>();
            details.put("calls", calls);
            details.put("latencyMs", latency());
            return details;
        }
    }
}
