package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ToolDescription;
import online.putl.harness.Communication;
import online.putl.harness.ContextAssembler;
import online.putl.harness.Harness;
import online.putl.harness.Role;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;
import online.putl.harness.runtime.tool.Tool;

import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 每次运行独立保留业务异常。Harness 会把模型和工具异常转换为状态，不能据此重试或丢掉调度错误码。 */
final class HarnessRun implements Communication {
    private final StreamingControl control;
    private final Consumer<StreamDelta> output;
    private RuntimeException failure;

    HarnessRun() {
        this(StreamingControl.noop(), ignored -> {});
    }

    HarnessRun(StreamingControl control, Consumer<StreamDelta> output) {
        this.control = control;
        this.output = output;
    }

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

    <T> T invoke(Supplier<T> operation) {
        if (failure != null) throw failure;
        try {
            return operation.get();
        } catch (RuntimeException ex) {
            failure = ex;
            throw ex;
        }
    }

    static ToolDescription describe(Tool.Spec spec) {
        return new ToolDescription(spec.name(), spec.description(), spec.parameters());
    }

    static String instructions(ModelRequest request) {
        return request.messages().stream().filter(block -> block.kind() == ContextAssembler.Kind.INSTRUCTION)
                .map(ContextAssembler.Block::text).reduce((a, b) -> a + "\n\n" + b).orElse(null);
    }

    RunResult execute(Harness harness, String task, Object... inputs) {
        try (var session = harness.open(inputs)) {
            return check(session.run(task));
        }
    }

    private RunResult check(RunResult result) {
        // 输出回调的错误对模型和用户均不可见，即使渠道捕获并包装了回调异常。
        if (result.status() == RunResult.Status.CANCELLED) throw new StreamingCancelledException();
        if (result.status() == RunResult.Status.RUNTIME_FAILED) throw new IllegalStateException("任务执行失败，请重试");
        if (failure != null) throw failure;
        return result;
    }
}
