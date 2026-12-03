package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.DraftReviewReport.EvidenceReference;
import com.putl.agentservice.model.vo.DraftReviewReport.Finding;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class DraftEvidenceReview {

    private final ModelTaskExecutor engine;
    private final DraftEvidenceReviewTask task;

    public DraftEvidenceReview(ModelTaskExecutor engine, DraftEvidenceReviewTask task) {
        this.engine = engine;
        this.task = task;
    }

    public DraftReviewReport review(DraftDetailDTO draft, List<Evidence> evidence) {
        String content = draft.getContent();
        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException("草稿正文为空，无法审稿");
        }
        Map<String, Evidence> sources = indexEvidence(evidence == null ? List.of() : evidence);
        var invocation = engine.execute(task, ModelTaskContext.builder().currentContent(content)
                .reviewEvidence(List.copyOf(sources.values())).build());
        var assessment = invocation == null ? null : invocation.getData();
        if (assessment == null || assessment.findings() == null) {
            throw new IllegalStateException("模型未返回完整的审稿结果");
        }
        List<Finding> findings = assessment.findings().stream()
                .map(item -> locate(content, item, sources))
                .sorted(Comparator.comparingInt(Finding::startOffset))
                .toList();
        return new DraftReviewReport(draft.getDraftId(), draft.getCurrentVersionNo(),
                DraftEvidenceReviewTask.RULE_VERSION, findings);
    }

    private Map<String, Evidence> indexEvidence(List<Evidence> entries) {
        Map<String, Evidence> sources = new LinkedHashMap<>();
        for (Evidence item : entries) {
            if (item == null || !StringUtils.hasText(item.sourceId()) || !StringUtils.hasText(item.version())
                    || !StringUtils.hasText(item.excerpt())) {
                throw new IllegalArgumentException("每条审稿资料须提供资料 ID、版本和原文摘录");
            }
            if (sources.putIfAbsent(item.sourceId(), item) != null) {
                throw new IllegalArgumentException("同一次审稿的资料 ID 不能重复");
            }
        }
        return sources;
    }

    private Finding locate(String content, ClaimAssessment item, Map<String, Evidence> sources) {
        if (item == null || !StringUtils.hasText(item.claim()) || item.status() == null
                || !StringUtils.hasText(item.explanation()) || item.evidence() == null) {
            throw new IllegalStateException("模型返回的审稿条目缺少断言、状态、说明或资料列表");
        }
        int offset = content.indexOf(item.claim());
        if (offset < 0 || content.indexOf(item.claim(), offset + 1) >= 0) {
            throw new IllegalStateException("审稿断言无法唯一定位到基准草稿正文");
        }
        if ((item.status() == SupportStatus.MISSING) != item.evidence().isEmpty()) {
            throw new IllegalStateException("审稿状态与引用的资料不一致");
        }
        List<EvidenceReference> references = item.evidence().stream().map(quote -> reference(quote, sources)).toList();
        return new Finding(offset, offset + item.claim().length(), item.claim(), item.status(), item.explanation(), references);
    }

    private EvidenceReference reference(Quote quote, Map<String, Evidence> sources) {
        Evidence source = quote == null ? null : sources.get(quote.sourceId());
        if (source == null || !StringUtils.hasText(quote.quote()) || !source.excerpt().contains(quote.quote())) {
            throw new IllegalStateException("审稿引文无法定位到本次提交的资料摘录");
        }
        return new EvidenceReference(source.sourceId(), source.version(), source.locator(), quote.quote());
    }
}
