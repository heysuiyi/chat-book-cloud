package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.AiInvocationResult;
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime.Stage;
import online.putl.harness.Role;
import online.putl.harness.client.Decision;
import online.putl.harness.client.StreamingModelClient;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** 无工具的单轮任务。仅交付经阶段验收的完整 DTO，保留渠道返回的原始计量。 */
public record WritingTask(String name, StreamingControl control) {
    public WritingTask(String name) {
        this(name, StreamingControl.noop());
    }

    public <T> Optional<AiInvocationResult<T>> optional(Supplier<AiInvocationResult<T>> call) {
        return Optional.ofNullable(execute("", null, (instructions, chunks) -> call.get(),
                data -> data == null ? "未返回结果" : null).reply);
    }

    /** 校验函数接收可能为空的解析结果，返回拒绝原因，验收通过时返回 null。 */
    public <T> AiInvocationResult<T> run(Supplier<AiInvocationResult<T>> call, Function<T, String> validate) {
        return run("", null, (instructions, chunks) -> call.get(), validate);
    }

    <T> AiInvocationResult<T> run(String instructions, Consumer<String> preview,
                                  BiFunction<String, Consumer<String>, AiInvocationResult<T>> call,
                                  Function<T, String> validate) {
        var result = execute(instructions, preview, call, validate);
        if (result.issue != null) throw new IllegalStateException(result.issue);
        return result.reply;
    }

    private static final class Result<T> {
        AiInvocationResult<T> reply;
        String issue;
    }

    private <T> Result<T> execute(String instructions, Consumer<String> preview,
                                  BiFunction<String, Consumer<String>, AiInvocationResult<T>> call,
                                  Function<T, String> validate) {
        var run = new HarnessRun();
        var role = new Role("assistant", instructions, Set.of());
        var response = new Result<T>();
        StreamingModelClient model = (request, emit) -> run.invoke(() -> {
            response.reply = call.apply(HarnessRun.instructions(request), preview == null ? null : emit);
            return new Decision.Finish("");
        });
        var harness = Harness.builder().model(model).maxTurns(1)
                .runtime((task, tools) -> List.of(new Stage(role, task, (request, finish) -> {
                    response.issue = validate.apply(response.reply == null ? null : response.reply.getData());
                    return response.issue == null;
                })))
                .workspace(context -> context.communication(new WritingStream(control, delta -> {
                    if (preview != null) preview.accept(delta.text());
                }))).build();
        var result = run.execute(harness, name);
        switch (result.status()) {
            case COMPLETED -> { return response; }
            case REJECTED -> {
                response.reply = null;
                return response;
            }
            default -> throw new IllegalStateException(name + "未正常完成：" + result.status());
        }
    }
}
