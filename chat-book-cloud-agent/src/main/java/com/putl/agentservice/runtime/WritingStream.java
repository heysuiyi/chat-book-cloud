package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import online.putl.harness.Communication;
import online.putl.harness.Role;
import online.putl.harness.core.StreamDelta;

import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** 当前工作区的取消信号及模型、工具进度出口。 */
record WritingStream(StreamingControl control, Consumer<StreamDelta> output) implements Communication {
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
}
