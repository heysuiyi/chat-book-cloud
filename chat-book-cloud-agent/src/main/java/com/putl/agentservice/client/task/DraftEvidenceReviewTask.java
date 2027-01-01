package com.putl.agentservice.client.task;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.DraftReviewReport.ReviewFocus;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.client.task.PromptText.json;

@Component
@RequiredArgsConstructor
public class DraftEvidenceReviewTask implements ModelTask<DraftEvidenceReviewTask.Input, DraftEvidenceReviewTask.Assessment> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    public static final String RULE_VERSION = "evidence-support-v2";
    public static final String CHAPTER_DEPENDENCY_RULE_VERSION = "chapter-dependency-evidence-v1";

    @Override
    public String taskCode() {
        return "draft_evidence_review";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        String prompt = templates.load(PromptTemplates.DRAFT_EVIDENCE_REVIEW)
                + "\n\n" + scope(input) + "\n\n" + example(input);
        return requests.optimize(0.1, prompt).schema(TaskSchemas.evidence(input.section() != null, input.hasEvidence()))
                .addUserMessage(json(input)).build();
    }

    private static String scope(Input input) {
        if (input.focus() != null) {
            return """
                    本轮只复验修复处及复用同一结论的陈述。对照 focus.originalClaim 和 focus.explanation 检查问题是否解决。
                    至少一条 claim 必须逐字等于 focus.revisedClaim，即使重复也不扩写，系统按 startOffset 定位。
                    其他段落若仍把局部结果推广到全部场景，也要单独指出。换了措辞仍缺证据时如实报告。""";
        }
        if (input.chapterDependencyReview()) {
            return """
                    只核查与本次前置章摘录有关的陈述，逐一比对术语、数值及适用条件。冲突用 INSUFFICIENT 并引用前置章原文。
                    没有相关陈述时 findings 用 []，不评价未选中的章节。""";
        }
        if (input.section() != null) {
            return """
                    本轮复验单节。证据仅为计划材料，section.previousSummary 只说明衔接。
                    独立判断正文是否实际回答 section.objective，只有标题提及目标不算覆盖。
                    顶层始终返回 objectiveCovered 布尔值及非空的 objectiveExplanation，写明完成处或缺口。无事实可核查时 findings 用 []。""";
        }
        return "本轮核查整篇正文。没有可核验的事实时 findings 用 []。";
    }

    private static String example(Input input) {
        ClaimAssessment finding;
        if (!input.hasEvidence()) {
            finding = new ClaimAssessment("实测耗时 40 ms。", SupportStatus.MISSING, "未提供测量记录。", List.of());
        } else if (input.chapterDependencyReview() || input.focus() != null) {
            finding = new ClaimAssessment("所有负载下都耗时 40 ms。", SupportStatus.INSUFFICIENT, "记录仅覆盖固定负载。",
                    List.of(new Quote("测量记录", "固定负载下耗时 40 ms")));
        } else {
            finding = new ClaimAssessment("实测耗时 40 ms。", SupportStatus.SUPPORTED, "记录中的耗时与正文一致。",
                    List.of(new Quote("测量记录", "耗时 40 ms")));
        }
        var example = input.section() == null ? new Assessment(List.of(finding))
                : new Assessment(List.of(finding), true, "本节给出了目标要求的测量耗时。");
        return "只返回一个 JSON 对象。下例仅示范格式，断言、判断和引用须来自本次输入。\n" + json(example);
    }

    @Override
    public Assessment parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, Assessment.class);
    }

    public record Input(String title, String summary, String content, List<Evidence> evidence, ReviewFocus focus,
                        @JsonInclude(JsonInclude.Include.NON_NULL) FirstDraftSection section,
                        @JsonIgnore boolean chapterDependencyReview) {
        public Input {
            if ((focus != null && section != null) || (chapterDependencyReview && (focus != null || section != null))) {
                throw new IllegalArgumentException("一次审查只接受一个范围");
            }
        }

        boolean hasEvidence() {
            return evidence != null && !evidence.isEmpty();
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Assessment(List<ClaimAssessment> findings, Boolean objectiveCovered, String objectiveExplanation) {
        public Assessment(List<ClaimAssessment> findings) {
            this(findings, null, null);
        }
    }

    public record ClaimAssessment(String claim, SupportStatus status, String explanation, List<Quote> evidence) {
    }

    public record Quote(String sourceId, String quote) {
    }
}
