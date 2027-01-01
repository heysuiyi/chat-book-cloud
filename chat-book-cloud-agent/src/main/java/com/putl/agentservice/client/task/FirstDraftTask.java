package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.putl.agentservice.client.task.PromptText.json;

@Component
@RequiredArgsConstructor
public class FirstDraftTask implements ModelTask<FirstDraftTask.Input, ArticleDraftResult> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    public sealed interface Input extends ModelTask.Options permits Manuscript, Section, FromEvidence {
        WritingPlan plan();
    }

    public record Manuscript(WritingPlan plan, AgentModelSelection selection) implements Input {
        @Override
        public String instructions() {
            return "当前为写作状态。交付整篇文章，省去开场答复、追问和写作过程。";
        }
    }

    public record Section(WritingPlan plan, FirstDraftSection section, FirstDraftSection.Repair repair,
                          AgentModelSelection selection, AtomicReference<ModelTarget> affinity) implements Input {}

    public record FromEvidence(WritingPlan plan, List<Evidence> evidence) implements Input {}

    @Override
    public String taskCode() {
        return "article_generate";
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    @Override
    public ModelRequest createRequest(Input input) {
        if (input.plan() == null) {
            throw new IllegalArgumentException("生成首稿需要写作素材");
        }
        if (input instanceof Section part) {
            String prompt = templates.article(PromptTemplates.FIRST_DRAFT_SECTION);
            if (part.repair() != null) {
                prompt += "\n\n按 repair.issues 修订本节，bodyLine 从正文第 1 行计。保留 repair.candidate 的合格部分，"
                        + "缺少候选则按原目标重写。遇到依据不足，恢复限定、撤回无依据的断言或说明缺口，不能只换措辞。";
            }
            return generate(prompt, new SectionInput(part.plan(), part.section(), part.repair()));
        }
        if (input instanceof FromEvidence project) {
            if (project.evidence() == null || project.evidence().stream().noneMatch(item ->
                    item != null && item.excerpt() != null && !item.excerpt().isBlank())) {
                throw new IllegalArgumentException("项目成稿需要非空的资料摘录");
            }
            return generate(templates.article(PromptTemplates.FIRST_DRAFT_PROJECT), project);
        }
        return generate(templates.article(PromptTemplates.FIRST_DRAFT), input.plan());
    }

    private ModelRequest generate(String prompt, Object data) {
        return requests.generate(0.2, prompt).schema(TaskSchemas.article()).addUserMessage(json(data)).build();
    }

    @Override
    public ArticleDraftResult parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, ArticleDraftResult.class);
    }

    private record SectionInput(WritingPlan plan, FirstDraftSection section, FirstDraftSection.Repair repair) {
    }
}
