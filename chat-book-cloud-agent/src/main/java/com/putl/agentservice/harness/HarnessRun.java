package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ToolDescription;
import online.putl.harness.Communication;
import online.putl.harness.ContextAssembler;
import online.putl.harness.Harness;
import online.putl.harness.Role;
import online.putl.harness.TaskRequest;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;
import online.putl.harness.runtime.tool.Tool;

import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** 业务异常仅由宿主恢复。输出失败和运行时错误不能把底层异常带进回复。 */
record HarnessRun(StreamingControl control, Consumer<StreamDelta> output) implements Communication {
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

    static ToolDescription describe(Tool.Spec spec) {
        return new ToolDescription(spec.name(), spec.description(), spec.parameters());
    }

    static String instructions(ModelRequest request) {
        return request.messages().stream().filter(block -> block.kind() == ContextAssembler.Kind.INSTRUCTION)
                .map(ContextAssembler.Block::text).reduce((a, b) -> a + "\n\n" + b).orElse(null);
    }

    static RunResult execute(Harness harness, String task, Object... inputs) {
        try (var session = harness.open(inputs)) {
            return checked(session.run(task));
        }
    }

    static RunResult chat(Harness harness, WritingWorkspace input, String mode) {
        try (var session = harness.open(input)) {
            return checked(session.newRun(new TaskRequest("写作对话")).approvalMode(mode).run());
        }
    }

    private static RunResult checked(RunResult result) {
        if (result.status() == RunResult.Status.CANCELLED) throw new StreamingCancelledException();
        result.failure().ifPresent(HarnessRun::propagate);
        if (result.status() == RunResult.Status.CONTEXT_LIMIT) {
            throw new ModelDispatchException(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT);
        }
        return result;
    }

    private static void propagate(RunResult.Failure failure) {
        switch (failure.source()) {
            case MODEL, TOOL_AUTHORIZATION, TOOL_EXECUTION -> {
                if (failure.cause().orElse(null) instanceof RuntimeException business) throw business;
                throw new IllegalStateException("模型或工具执行失败，请稍后重试");
            }
            case OUTPUT, RUNTIME -> throw new IllegalStateException("任务执行失败，请重试");
        }
    }
}
