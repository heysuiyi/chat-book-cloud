package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.response.ModelOutput;
import com.putl.agentservice.model.dto.AgentModelSelection;

import java.util.concurrent.atomic.AtomicReference;

/** 一次渠道请求。每项任务只接受自己的输入，只有完整响应才可解析为业务结果。 */
public interface ModelTask<I, O> {
    String taskCode();

    ModelRequest createRequest(I input);

    /** 预算预检和渠道派发使用同一套任务模板与运行时指令。 */
    default ModelRequest prepare(I input) {
        var request = createRequest(input);
        return input instanceof Options options ? request.withInstructions(options.instructions()) : request;
    }

    O parseResponse(String rawText);

    default O parseOutput(ModelOutput output) {
        if (output.call() != null) throw new IllegalStateException("当前任务不接受工具调用");
        return parseResponse(output.text());
    }

    default boolean supportsStreaming() {
        return false;
    }

    /** 由宿主提供的路由和指令，不能序列化到用户资料中。 */
    interface Options {
        Options DEFAULT = new Options() {};

        default AgentModelSelection selection() { return null; }
        default AtomicReference<ModelTarget> affinity() { return null; }
        default String instructions() { return null; }
    }
}
