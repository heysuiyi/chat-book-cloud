package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue.Code;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
class SectionContentReview {

    private final ModelTaskExecutor engine;
    private final DraftEvidenceReviewTask task;

    SectionContentReview(ModelTaskExecutor engine, DraftEvidenceReviewTask task) {
        this.engine = engine;
        this.task = task;
    }

    static Map<String, Evidence> sources(List<String> materials, int planVersion) {
        Map<String, Evidence> sources = new LinkedHashMap<>();
        for (int i = 0; i < materials.size(); i++) {
            String id = "plan-material-" + (i + 1);
            sources.put(id, new Evidence(id, "plan-v" + planVersion, null, materials.get(i)));
        }
        return sources;
    }

    List<Issue> check(ArticleDraftResult draft, FirstDraftSection section, Map<String, Evidence> sources,
                      StreamingControl control, List<AiInvocationResult<?>> usage) {
        var result = engine.execute(task, ModelTaskContext.builder().firstDraftSection(section)
                .currentTitle(draft.getTitle()).currentSummary(draft.getSummary()).currentContent(draft.getContent())
                .reviewEvidence(List.copyOf(sources.values())).build(), null, control);
        control.throwIfCancelled();
        if (result != null) usage.add(result);
        var assessment = result == null ? null : result.getData();
        if (assessment == null || assessment.objectiveCovered() == null || assessment.findings() == null
                || !StringUtils.hasText(assessment.objectiveExplanation())) {
            return List.of(new Issue(Code.REVIEW_UNVERIFIABLE, null, "复验缺少完整的节目标或材料核对结果。"));
        }
        List<Issue> issues = new ArrayList<>();
        if (!assessment.objectiveCovered()) {
            issues.add(new Issue(Code.OBJECTIVE_NOT_COVERED, null, assessment.objectiveExplanation()));
        }
        for (var item : assessment.findings()) {
            try {
                var finding = DraftEvidenceReview.locate(draft.getContent(), item, sources, null);
                if (finding.status() == SupportStatus.SUPPORTED) continue;
                int line = draft.getContent().substring(0, finding.startOffset()).split("\r\n|\r|\n", -1).length;
                var code = finding.status() == SupportStatus.MISSING ? Code.MATERIAL_MISSING : Code.MATERIAL_INSUFFICIENT;
                issues.add(new Issue(code, line, finding.explanation(), finding.claim(), finding.evidence()));
            } catch (IllegalStateException invalid) {
                issues.add(new Issue(Code.REVIEW_UNVERIFIABLE, null, invalid.getMessage()));
            }
        }
        return List.copyOf(issues);
    }
}
