package com.putl.agentservice.draft;

import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.runtime.WritingTask;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.mapper.FirstDraftSectionMapper;
import com.putl.agentservice.mapper.FirstDraftSectionMapper.Key;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue;
import com.putl.agentservice.model.vo.FirstDraftSection.Repair;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.runtime.DraftReviewStages;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Component
public class SectionalFirstDraft {

    static final String RULE_VERSION = "sectional-v4";
    static final String LEGACY_RULE_VERSION = "sectional-v2";

    private final ModelTaskExecutor engine;
    private final FirstDraftTask draftTask;
    private final ArticleSummaryTask summaryTask;
    private final FirstDraftSectionMapper checkpoints;
    private final SectionContentReview contentReview;

    public SectionalFirstDraft(ModelTaskExecutor engine, FirstDraftTask draftTask, ArticleSummaryTask summaryTask,
                               FirstDraftSectionMapper checkpoints, SectionContentReview contentReview) {
        this.engine = engine;
        this.draftTask = draftTask;
        this.summaryTask = summaryTask;
        this.checkpoints = checkpoints;
        this.contentReview = contentReview;
    }

    AiInvocationResult<ArticleDraftResult> generate(int sessionId, int planVersion, WritingPlan plan, StreamingControl control,
                                                   Consumer<SectionProgress> onSection, Consumer<String> chunks) {
        return generate(sessionId, planVersion, plan, null, control, onSection, chunks);
    }

    AiInvocationResult<ArticleDraftResult> generate(int sessionId, int planVersion, WritingPlan plan,
                                                   AgentModelSelection selection, StreamingControl control,
                                                   Consumer<SectionProgress> onSection, Consumer<String> chunks) {
        if (plan.outline().isEmpty()) {
            throw new IllegalArgumentException("按节生成需要已确认的提纲条目");
        }
        String goal = plan.goal().lines().map(String::strip).filter(StringUtils::hasText).collect(Collectors.joining(" "));
        String title = limit(goal, 255); // Article 草稿标题的存储上限。
        String previousSummary = "";
        StringBuilder content = new StringBuilder();
        List<AiInvocationResult<?>> usage = new ArrayList<>();
        var sources = SectionContentReview.sources(plan.materials(), planVersion);
        int position = 0;
        var legacyVersions = new ArrayList<>(List.of("sectional-v3", LEGACY_RULE_VERSION, "sectional-v1"));
        for (String objective : plan.outline()) {
            control.throwIfCancelled();
            position++;
            var section = new FirstDraftSection("section-" + position, position, plan.outline().size(), objective, previousSummary);
            var key = new Key(sessionId, planVersion, RULE_VERSION, position);
            var draft = checkpoints.find(key);
            Map<String, ArticleDraftResult> legacy = new LinkedHashMap<>();
            for (String version : legacyVersions) {
                var saved = checkpoints.find(new Key(sessionId, planVersion, version, position));
                if (saved != null) legacy.put(version, saved);
            }
            var promotion = draft != null ? null : legacy.values().stream().distinct()
                    .filter(candidate -> assess(() -> candidate, section, sources, control, usage).accepted())
                    .findFirst().orElse(null);
            if (onSection != null) onSection.accept(new SectionProgress(section, draft != null || promotion != null));
            if (draft == null) {
                var candidate = promotion != null ? promotion : generateSection(plan, section, sources, selection, control, usage);
                control.throwIfCancelled();
                checkpoints.saveIfAbsent(key, candidate);
                draft = checkpoints.find(key);
            }
            control.throwIfCancelled();
            var issues = SectionDraftQuality.check(draft);
            if (!issues.isEmpty()) throw new QualityFailure(section, issues);
            // 旧节只能沿连续且相同的前缀采用，前一节变化后，后续节要用新摘要生成。
            var canonical = draft;
            legacyVersions.removeIf(version -> !canonical.equals(legacy.get(version)));
            String block = (position == 1 ? "" : "\n\n") + SectionDraftQuality.markdown(draft.getTitle().strip(), draft.getContent());
            content.append(block);
            previousSummary = limit(Objects.toString(draft.getSummary(), "").strip(), 400);
            if (chunks != null) {
                if (position == 1) chunks.accept("{\"title\":" + JsonUtil.toJsonString(title) + ",\"content\":\"");
                String encoded = JsonUtil.toJsonString(block);
                chunks.accept(encoded.substring(1, encoded.length() - 1));
            }
        }

        String markdown = content.toString();
        var input = ModelTaskContext.builder().currentTitle(title).currentContent(markdown).build();
        var summary = new WritingTask("按节首稿摘要", control).run(() -> engine.execute(summaryTask, input, null, control),
                data -> data == null || !StringUtils.hasText(data.getSummary()) ? "按节首稿未返回可用的文章摘要" : null);
        String abstractText = summary.getData().getSummary().strip();
        usage.add(summary);
        if (chunks != null) chunks.accept("\",\"summary\":" + JsonUtil.toJsonString(abstractText) + "}");

        return new AiInvocationResult<>(new ArticleDraftResult(title, abstractText, markdown),
                usage.stream().mapToInt(item -> Objects.requireNonNullElse(item.getTokenInput(), 0)).sum(),
                usage.stream().mapToInt(item -> Objects.requireNonNullElse(item.getTokenOutput(), 0)).sum(),
                usage.stream().mapToInt(item -> Objects.requireNonNullElse(item.getLatencyMs(), 0)).sum(),
                usage.stream().map(AiInvocationResult::getModel).filter(StringUtils::hasText).distinct().collect(Collectors.joining(", ")));
    }

    private ArticleDraftResult generateSection(WritingPlan plan, FirstDraftSection section, Map<String, Evidence> sources,
                                                AgentModelSelection selection, StreamingControl control,
                                                List<AiInvocationResult<?>> usage) {
        Repair repair = null;
        var affinity = new java.util.concurrent.atomic.AtomicReference<com.putl.agentservice.client.engine.dispatch.ModelTarget>();
        for (int attempt = 0; ; attempt++) {
            var input = ModelTaskContext.builder().writingPlan(plan).firstDraftSection(section)
                    .firstDraftSectionRepair(repair).modelSelection(selection).routeAffinity(affinity).build();
            var result = assess(() -> {
                var response = engine.execute(draftTask, input, null, control);
                if (response != null) usage.add(response);
                return response == null ? null : response.getData();
            }, section, sources, control, usage);
            if (result.accepted()) return result.candidate();
            if (attempt == 1) throw new QualityFailure(section, result.feedback());
            repair = new Repair(result.candidate(), result.feedback());
        }
    }

    // 旧检查点由宿主发布候选，复用相同的预检和评审，不重复请求作者模型。
    private DraftReviewStages.Outcome<List<Issue>> assess(Supplier<ArticleDraftResult> candidate, FirstDraftSection section,
                                                         Map<String, Evidence> sources, StreamingControl control,
                                                         List<AiInvocationResult<?>> usage) {
        return DraftReviewStages.attempt(control, candidate, SectionDraftQuality::check,
                draft -> contentReview.check(draft, section, sources, control, usage), List::isEmpty);
    }

    record SectionProgress(FirstDraftSection section, boolean reused) {
    }

    static final class QualityFailure extends IllegalStateException {
        final String sectionId;
        final List<Issue> issues;

        QualityFailure(FirstDraftSection section, List<Issue> issues) {
            super(message(section, issues.get(0)));
            this.sectionId = section.id();
            this.issues = issues;
        }

        private static String message(FirstDraftSection section, Issue issue) {
            String line = issue.bodyLine() == null ? "" : "正文第 " + issue.bodyLine() + " 行";
            return "第 " + section.position() + " 节" + line + "未通过检查。" + issue.message();
        }
    }

    private String limit(String text, int max) {
        int length = text.codePointCount(0, text.length());
        return length <= max ? text : text.substring(0, text.offsetByCodePoints(0, max));
    }
}
