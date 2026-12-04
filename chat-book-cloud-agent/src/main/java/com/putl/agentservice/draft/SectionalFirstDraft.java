package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.FirstDraftSectionReviewTask;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.mapper.FirstDraftSectionMapper;
import com.putl.agentservice.mapper.FirstDraftSectionMapper.Key;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue.Code;
import com.putl.agentservice.model.vo.FirstDraftSection.Repair;
import com.putl.agentservice.model.vo.WritingPlan;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Component
public class SectionalFirstDraft {

    static final String RULE_VERSION = "sectional-v3";
    static final String STRUCTURAL_RULE_VERSION = "sectional-v2";
    static final String LEGACY_RULE_VERSION = "sectional-v1";
    private static final EnumSet<Code> REVIEW_CODES = EnumSet.of(
            Code.OBJECTIVE_GAP, Code.MATERIAL_GAP, Code.UNSUPPORTED_CLAIM);

    private final ModelTaskExecutor engine;
    private final FirstDraftTask draftTask;
    private final FirstDraftSectionReviewTask reviewTask;
    private final ArticleSummaryTask summaryTask;
    private final FirstDraftSectionMapper checkpoints;

    public SectionalFirstDraft(ModelTaskExecutor engine, FirstDraftTask draftTask, FirstDraftSectionReviewTask reviewTask,
                               ArticleSummaryTask summaryTask, FirstDraftSectionMapper checkpoints) {
        this.engine = engine;
        this.draftTask = draftTask;
        this.reviewTask = reviewTask;
        this.summaryTask = summaryTask;
        this.checkpoints = checkpoints;
    }

    AiInvocationResult<ArticleDraftResult> generate(int sessionId, int planVersion, WritingPlan plan, StreamingControl control,
                                                   Consumer<SectionProgress> onSection, Consumer<String> chunks) {
        if (plan.outline().isEmpty()) {
            throw new IllegalArgumentException("按节生成需要已确认的提纲条目");
        }
        String goal = plan.goal().lines().map(String::strip).filter(StringUtils::hasText).collect(Collectors.joining(" "));
        String title = limit(goal, 255); // Article 草稿标题的存储上限。
        String previousSummary = "";
        StringBuilder content = new StringBuilder();
        List<AiInvocationResult<?>> usage = new ArrayList<>();
        int position = 0;
        String legacyRule = checkpoints.find(new Key(sessionId, planVersion, STRUCTURAL_RULE_VERSION, 1)) == null
                ? LEGACY_RULE_VERSION : STRUCTURAL_RULE_VERSION;
        for (String objective : plan.outline()) {
            control.throwIfCancelled();
            position++;
            var section = new FirstDraftSection("section-" + position, position, plan.outline().size(), objective, previousSummary);
            var key = new Key(sessionId, planVersion, RULE_VERSION, position);
            var draft = checkpoints.find(key);
            var legacy = legacyRule == null ? null : checkpoints.find(new Key(sessionId, planVersion, legacyRule, position));
            boolean promote = draft == null && legacy != null && check(plan, section, legacy, control, usage).isEmpty();
            if (onSection != null) onSection.accept(new SectionProgress(section, draft != null || promote));
            if (draft == null) {
                var candidate = promote ? legacy : generateSection(plan, section, control, usage);
                control.throwIfCancelled();
                checkpoints.saveIfAbsent(key, candidate);
                draft = checkpoints.find(key);
            }
            control.throwIfCancelled();
            var issues = SectionDraftQuality.check(draft);
            if (!issues.isEmpty()) throw new QualityFailure(section, issues);
            // 旧节只能沿连续且相同的前缀采用，前一节变化后，后续节要用新摘要生成。
            if (legacy == null || !legacy.equals(draft)) legacyRule = null;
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
        control.throwIfCancelled();
        var summary = engine.execute(summaryTask, ModelTaskContext.builder().currentTitle(title)
                .currentContent(markdown).build(), null, control);
        control.throwIfCancelled();
        if (summary == null || summary.getData() == null || !StringUtils.hasText(summary.getData().getSummary())) {
            throw new IllegalStateException("按节首稿未返回可用的文章摘要");
        }
        String abstractText = summary.getData().getSummary().strip();
        usage.add(summary);
        if (chunks != null) chunks.accept("\",\"summary\":" + JsonUtil.toJsonString(abstractText) + "}");

        return new AiInvocationResult<>(new ArticleDraftResult(title, abstractText, markdown),
                usage.stream().mapToInt(item -> Objects.requireNonNullElse(item.getTokenInput(), 0)).sum(),
                usage.stream().mapToInt(item -> Objects.requireNonNullElse(item.getTokenOutput(), 0)).sum(),
                usage.stream().mapToInt(item -> Objects.requireNonNullElse(item.getLatencyMs(), 0)).sum(),
                usage.stream().map(AiInvocationResult::getModel).filter(StringUtils::hasText).distinct().collect(Collectors.joining(", ")));
    }

    private ArticleDraftResult generateSection(WritingPlan plan, FirstDraftSection section, StreamingControl control,
                                                List<AiInvocationResult<?>> usage) {
        Repair repair = null;
        for (int attempt = 0; ; attempt++) {
            control.throwIfCancelled();
            var result = engine.execute(draftTask, ModelTaskContext.builder().writingPlan(plan)
                    .firstDraftSection(section).firstDraftSectionRepair(repair).build(), null, control);
            control.throwIfCancelled();
            if (result != null) usage.add(result);
            var draft = result == null ? null : result.getData();
            var issues = check(plan, section, draft, control, usage);
            if (issues.isEmpty()) return draft;
            if (attempt == 1) throw new QualityFailure(section, issues);
            repair = new Repair(draft, issues);
        }
    }

    private List<Issue> check(WritingPlan plan, FirstDraftSection section, ArticleDraftResult draft,
                              StreamingControl control, List<AiInvocationResult<?>> usage) {
        var structuralIssues = SectionDraftQuality.check(draft);
        if (!structuralIssues.isEmpty()) return structuralIssues;

        control.throwIfCancelled();
        var result = engine.execute(reviewTask, ModelTaskContext.builder().writingPlan(plan).firstDraftSection(section)
                .currentTitle(draft.getTitle()).currentSummary(draft.getSummary()).currentContent(draft.getContent())
                .build(), null, control);
        control.throwIfCancelled();
        var issues = result == null || result.getData() == null ? null : result.getData().issues();
        long bodyLines = draft.getContent().lines().count();
        if (issues == null || issues.stream().anyMatch(issue -> issue == null || !REVIEW_CODES.contains(issue.code())
                || !StringUtils.hasText(issue.message())
                || (issue.bodyLine() != null && (issue.bodyLine() < 1 || issue.bodyLine() > bodyLines)))) {
            throw new IllegalStateException("第 " + section.position() + " 节未返回有效的内容评审结果");
        }
        usage.add(result);
        return List.copyOf(issues);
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
