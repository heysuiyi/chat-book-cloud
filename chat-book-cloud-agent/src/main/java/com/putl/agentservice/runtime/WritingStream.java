package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import online.putl.harness.Communication;
import online.putl.harness.Harness;
import online.putl.harness.Role;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.client.StreamingModelClient;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;

import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** 每次写作请求独享一个只读运行。模型提示、真实渠道窗口和提交仍由业务服务处理。 */
record WritingStream(StreamingControl control, Consumer<StreamDelta> output) implements Communication {
    private static final int CONTEXT_BUDGET = 16_384;

    @Override
    public boolean cancelled() {
        return control.isCancelled();
    }

    @Override
    public void progress(Role actor, StreamDelta delta) {
        try {
            output.accept(delta);
        } catch (StreamingCancelledException cancelled) {
            throw new CancellationException();
        }
    }

    RunResult run(String task, int turns, BiConsumer<WorkspaceContext, HarnessRun> prepare, StreamingModelClient client) {
        var run = new HarnessRun();
        StreamingModelClient gateway = (request, emit) -> run.invoke(() -> client.stream(request, emit));
        var harness = Harness.builder().model(gateway).maxTurns(turns).contextBudget(CONTEXT_BUDGET)
                .workspace(context -> {
                    context.communication(this);
                    prepare.accept(context, run);
                }).build();
        var result = run.execute(harness, task);
        if (result.status() != RunResult.Status.COMPLETED && result.status() != RunResult.Status.DUPLICATE_CALL) {
            throw new IllegalStateException("写作任务未正常完成：" + result.status());
        }
        return result;
    }
}
