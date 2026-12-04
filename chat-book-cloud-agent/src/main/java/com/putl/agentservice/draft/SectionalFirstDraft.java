package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.mapper.FirstDraftSectionMapper;
import com.putl.agentservice.mapper.FirstDraftSectionMapper.Key;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.model.vo.WritingPlan;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Component
public class SectionalFirstDraft {

    static final String RULE_VERSION = "sectional-v1";

    private final ModelTaskExecutor engine;
    private final FirstDraftTask draftTask;
    private final ArticleSummaryTask summaryTask;
    private final FirstDraftSectionMapper checkpoints;

    public SectionalFirstDraft(ModelTaskExecutor engine, FirstDraftTask draftTask, ArticleSummaryTask summaryTask,
                               FirstDraftSectionMapper checkpoints) {
        this.engine = engine;
        this.draftTask = draftTask;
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
        for (String objective : plan.outline()) {
            control.throwIfCancelled();
            position++;
            var section = new FirstDraftSection("section-" + position, position, plan.outline().size(), objective, previousSummary);
            var key = new Key(sessionId, planVersion, RULE_VERSION, position);
            var draft = checkpoints.find(key);
            if (onSection != null) onSection.accept(new SectionProgress(section, draft != null));
            if (draft == null) {
                var invocation = engine.execute(draftTask, ModelTaskContext.builder().writingPlan(plan)
                        .firstDraftSection(section).build(), null, control);
                control.throwIfCancelled();
                var candidate = requireSection(invocation == null ? null : invocation.getData(), position);
                checkpoints.saveIfAbsent(key, candidate);
                draft = checkpoints.find(key);
                usage.add(invocation);
            }
            control.throwIfCancelled();
            requireSection(draft, position);
            String block = (position == 1 ? "" : "\n\n") + "## " + draft.getTitle().strip() + "\n\n" + draft.getContent();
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

    private ArticleDraftResult requireSection(ArticleDraftResult draft, int position) {
        if (draft == null || !StringUtils.hasText(draft.getTitle()) || draft.getTitle().strip().lines().count() != 1
                || !StringUtils.hasText(draft.getContent())) {
            throw new IllegalStateException("第 " + position + " 节没有可用的标题和正文");
        }
        return draft;
    }

    record SectionProgress(FirstDraftSection section, boolean reused) {
    }

    private String limit(String text, int max) {
        int length = text.codePointCount(0, text.length());
        return length <= max ? text : text.substring(0, text.offsetByCodePoints(0, max));
    }
}
