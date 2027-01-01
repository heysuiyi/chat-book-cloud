package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import online.putl.harness.Communication;
import online.putl.harness.core.RunCall;
import online.putl.harness.core.RunResult;

import java.util.concurrent.CancellationException;

/** 一次提交的取消、进度和异常边界。 */
record HarnessRun(StreamingControl control) implements Communication {
    @Override
    public boolean cancelled() {
        return control.isCancelled();
    }

    RunResult execute(RunCall call) {
        control.throwIfCancelled();
        // RunCall 在 result() 时才执行。仅在执行期间订阅，防止上一轮的取消回调留在长任务中。
        try (var registration = control.subscribeCancellation(call::cancel)) {
            var result = checked(call);
            control.throwIfCancelled();
            return result;
        }
    }

    static RunResult checked(RunCall call) {
        RunResult result;
        try {
            result = call.result();
        } catch (CancellationException cancelled) {
            throw new StreamingCancelledException();
        } catch (IllegalStateException failure) {
            // RunCall 将监听器异常包在调用异常中。业务异常另由下方的 RunResult.failure 恢复。
            if (failure.getCause() instanceof StreamingCancelledException || failure.getCause() instanceof CancellationException) {
                throw new StreamingCancelledException();
            }
            throw new IllegalStateException("任务执行失败，请重试");
        }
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
                if (failure.cause().orElse(null) instanceof online.putl.harness.model.ModelException model
                        && model.getCause() instanceof RuntimeException business) throw business;
                if (failure.cause().orElse(null) instanceof RuntimeException business) throw business;
                throw new IllegalStateException("模型或工具执行失败，请稍后重试");
            }
            case OUTPUT, RUNTIME -> throw new IllegalStateException("任务执行失败，请重试");
        }
    }
}
