package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.WritingPlan;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

@Component
@RequiredArgsConstructor
class ManuscriptWriter {
    private final ModelTaskExecutor engine;
    private final FirstDraftTask task;

    AiInvocationResult<ArticleDraftResult> write(WritingPlan plan, AgentModelSelection selection,
                                                 Consumer<String> chunks, StreamingControl control) {
        if (control.isCancelled()) throw new StreamingCancelledException();
        var input = new FirstDraftTask.Manuscript(plan, selection);
        var preview = new Preview(chunks);
        try {
            return engine.execute(task, input, chunks == null ? null : preview, control);
        } finally {
            preview.finish(control);
        }
    }

    /** 交付失败必须阻止保存，即使渠道吞掉了接收端异常。 */
    private static final class Preview implements Consumer<String> {
        private Consumer<String> sink;
        private RuntimeException failure;

        Preview(Consumer<String> sink) {
            this.sink = sink;
        }

        @Override
        public synchronized void accept(String chunk) {
            if (sink == null) return;
            try {
                sink.accept(chunk);
            } catch (RuntimeException ex) {
                sink = null;
                failure = ex instanceof StreamingCancelledException ? ex : new IllegalStateException("首稿预览发送失败");
                throw failure;
            }
        }

        synchronized void finish(StreamingControl control) {
            sink = null;
            if (control.isCancelled()) throw new StreamingCancelledException();
            if (failure != null) throw failure;
        }
    }
}
