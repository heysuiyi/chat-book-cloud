package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import online.putl.harness.ContextAssembler;
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime.Stage;
import online.putl.harness.Role;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.core.CompletionChecks;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 一次候选生成与独立评审。返工时开启新运行，只带入业务允许的上一轮反馈。 */
public final class DraftReviewStages<F> {
    private static final Set<String> FIELDS = Set.of("title", "summary", "content");
    private static final Role AUTHOR = new Role("author", "", Set.of(), FIELDS, FIELDS);
    private static final Role REVIEWER = new Role("reviewer", "", Set.of(), FIELDS, Set.of());

    private ArticleDraftResult candidate;
    private F feedback;
    private boolean reviewed;

    private DraftReviewStages() {}

    public record Outcome<F>(ArticleDraftResult candidate, F feedback, boolean reviewed, boolean accepted) {}

    public static <F> Outcome<F> attempt(StreamingControl control, Supplier<ArticleDraftResult> generate,
                                          Function<ArticleDraftResult, F> validate, Function<ArticleDraftResult, F> review,
                                          Predicate<F> accepted) {
        var state = new DraftReviewStages<F>();
        var run = new HarnessRun(control, ignored -> {});
        var harness = Harness.builder().maxTurns(2)
                // 交接已生成的全文，避免 65,536 个 UTF-16 单元的默认预算拒绝长稿。渠道仍负责模型窗口。
                .contextBudget(Integer.MAX_VALUE)
                .runtime((task, tools) -> List.of(
                        new Stage(AUTHOR, task, CompletionChecks.publishes("title", "content")),
                        new Stage(REVIEWER, "独立评审候选", (request, finish) -> accepted.test(state.feedback))))
                .workspace(context -> {
                    context.communication(run);
                    for (String name : FIELDS) {
                        var field = ContextAssembler.artifact(name, 0, true);
                        context.data((view, role, task) -> REVIEWER.equals(role)
                                ? field.contribute(view, role, task) : List.of());
                    }
                })
                .model(request -> AUTHOR.id().equals(request.context().roleId())
                        ? state.publish(generate.get(), validate, accepted)
                        : state.review(request, review))
                .build();
        var result = HarnessRun.execute(harness, "生成候选");
        return switch (result.status()) {
            case COMPLETED -> new Outcome<>(result.value(ArticleDraftResult.class).orElseThrow(), state.feedback, true, true);
            case REJECTED -> new Outcome<>(state.candidate, state.feedback, state.reviewed, false);
            default -> throw new IllegalStateException("候选评审未正常完成：" + result.status());
        };
    }

    private Decision publish(ArticleDraftResult draft, Function<ArticleDraftResult, F> validate, Predicate<F> accepted) {
        candidate = draft;
        feedback = validate.apply(draft);
        return new Decision.Finish("", accepted.test(feedback) ? fields() : Map.of());
    }

    private Decision review(ModelRequest request, Function<ArticleDraftResult, F> review) {
        // Harness 会同时提供轮次等运行信息。只有作者发布的字段可以构成评审稿。
        var published = request.messages().stream()
                .filter(block -> FIELDS.contains(block.source()))
                .collect(Collectors.toMap(ContextAssembler.Block::source, ContextAssembler.Block::text));
        if (!published.equals(fields())) throw new IllegalStateException("送审版本已变化");
        String summary = candidate.getSummary() == null ? null : published.get("summary");
        var copy = new ArticleDraftResult(published.get("title"), summary, published.get("content"));
        reviewed = true;
        feedback = review.apply(copy);
        if (!copy.equals(candidate) || !published.equals(fields())) {
            throw new IllegalStateException("评审期间候选内容发生了变化");
        }
        return new Decision.Finish("").withValue(candidate);
    }

    private Map<String, String> fields() {
        return Map.of("title", candidate.getTitle(), "summary", Objects.toString(candidate.getSummary(), ""),
                "content", candidate.getContent());
    }
}
