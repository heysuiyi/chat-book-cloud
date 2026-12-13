package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import online.putl.harness.ContextAssembler;
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime.Stage;
import online.putl.harness.Role;
import online.putl.harness.client.Decision;
import online.putl.harness.core.CompletionChecks;
import online.putl.harness.core.RunResult;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** 一次候选生成与独立评审。返工时开启新运行，只带入业务允许的上一轮反馈。 */
public final class DraftReviewStages<F> {
    private static final Set<String> FIELDS = Set.of("title", "summary", "content");
    private static final Role AUTHOR = new Role("author", "", Set.of(), FIELDS, FIELDS);
    private static final Role REVIEWER = new Role("reviewer", "", Set.of(), FIELDS, Set.of());

    private final HarnessRun run = new HarnessRun();
    private ArticleDraftResult candidate;
    private F feedback;
    private boolean reviewed;

    private DraftReviewStages() {}

    public record Outcome<F>(ArticleDraftResult candidate, F feedback, boolean reviewed, boolean accepted) {}

    public static <F> Outcome<F> attempt(StreamingControl control, Supplier<ArticleDraftResult> generate,
                                          Function<ArticleDraftResult, F> validate, Function<ArticleDraftResult, F> review,
                                          Predicate<F> accepted) {
        var state = new DraftReviewStages<F>();
        var harness = Harness.builder().maxTurns(2)
                // 交接已生成的全文，避免 65,536 个 UTF-16 单元的默认预算拒绝长稿。渠道仍负责模型窗口。
                .contextBudget(Integer.MAX_VALUE)
                .runtime((task, tools) -> List.of(
                        new Stage(AUTHOR, task, CompletionChecks.publishes("title", "content")),
                        new Stage(REVIEWER, "独立评审候选", (request, finish) -> accepted.test(state.feedback))))
                .workspace(context -> {
                    context.communication(new WritingStream(control, delta -> {}));
                    // 网关接收结构化候选。三个字段必须完整可见且与已发布的同一份快照一致。
                    for (var key : FIELDS) {
                        var field = ContextAssembler.checkedArtifact(key, value -> value.equals(state.fields().get(key)));
                        context.data((view, role, task) -> role.equals(REVIEWER)
                                ? field.contribute(view, role, task) : List.of());
                    }
                })
                .model(request -> state.run.invoke(() -> {
                    if (AUTHOR.id().equals(request.context().roleId())) {
                        state.candidate = generate.get();
                        state.feedback = validate.apply(state.candidate);
                        return new Decision.Finish("", accepted.test(state.feedback) ? state.fields() : Map.of());
                    }
                    state.reviewed = true;
                    var published = state.fields();
                    state.feedback = review.apply(state.candidate);
                    if (!published.equals(state.fields())) throw new IllegalStateException("评审期间候选内容发生了变化");
                    return new Decision.Finish("");
                })).build();
        var result = state.run.execute(harness, "生成候选");
        return switch (result.status()) {
            case COMPLETED, REJECTED -> new Outcome<>(state.candidate, state.feedback, state.reviewed,
                    result.status() == RunResult.Status.COMPLETED);
            default -> throw new IllegalStateException("候选评审未正常完成：" + result.status());
        };
    }

    private Map<String, String> fields() {
        return Map.of("title", candidate.getTitle(), "summary", Objects.toString(candidate.getSummary(), ""),
                "content", candidate.getContent());
    }
}
