package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import online.putl.harness.Harness;
import online.putl.harness.core.RunResult;

import java.util.function.Supplier;

/** 每次运行独立保留业务异常。Harness 会把模型和工具异常转换为状态，不能据此重试或丢掉调度错误码。 */
public final class HarnessRun {
    private RuntimeException failure;

    public <T> T invoke(Supplier<T> operation) {
        if (failure != null) throw failure;
        try {
            return operation.get();
        } catch (RuntimeException ex) {
            failure = ex;
            throw ex;
        }
    }

    public RunResult execute(Harness harness, String task) {
        var result = harness.run(task);
        // 输出回调的错误对模型和用户均不可见，即使渠道捕获并包装了回调异常。
        if (result.status() == RunResult.Status.CANCELLED) throw new StreamingCancelledException();
        if (result.status() == RunResult.Status.RUNTIME_FAILED) throw new IllegalStateException("任务执行失败，请重试");
        if (failure != null) throw failure;
        return result;
    }
}
