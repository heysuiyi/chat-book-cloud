package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.DraftReviewReport.EvidenceReference;
import com.putl.agentservice.model.vo.DraftReviewReport.Finding;
import com.putl.agentservice.model.vo.DraftReviewReport.ReviewFocus;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.runtime.WritingTask;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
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
        return assess(draft, draft.getContent(), evidence, null, null, false, StreamingControl.noop());
    }

    public DraftReviewReport reviewChapterDependencies(DraftDetailDTO draft, List<Evidence> excerpts) {
        return assess(draft, draft.getContent(), excerpts, null, null, true, StreamingControl.noop());
    }

    public DraftReviewReport recheck(DraftDetailDTO draft, String content, List<Evidence> evidence,
                                     String expectedFingerprint, ReviewFocus focus, StreamingControl control) {
        return assess(draft, content, evidence, expectedFingerprint, focus, false, control);
    }

    private DraftReviewReport assess(DraftDetailDTO draft, String content, List<Evidence> evidence,
                                     String expectedFingerprint, ReviewFocus focus, boolean chapterDependencyReview,
                                     StreamingControl control) {
        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException("草稿正文为空，无法审稿");
        }
        Map<String, Evidence> sources = indexEvidence(evidence == null ? List.of() : evidence);
        List<Evidence> ordered = sources.values().stream().sorted(Comparator.comparing(Evidence::sourceId)).toList();
        String fingerprint = evidenceFingerprint(ordered);
        if (focus != null && !fingerprint.equals(expectedFingerprint)) {
            throw new IllegalArgumentException("审稿资料已变化，请重新审稿后再修复");
        }
        var input = ModelTaskContext.builder().currentTitle(draft.getTitle()).currentSummary(draft.getSummary())
                .currentContent(content).reviewEvidence(ordered).reviewFocus(focus)
                .chapterDependencyReview(chapterDependencyReview).build();
        var assessment = new WritingTask("稿件证据复核", control).run(() -> engine.execute(task, input, null, control),
                data -> data == null || data.findings() == null ? "模型未返回完整的审稿结果" : null).getData();
        List<Finding> findings = assessment.findings().stream()
                .map(item -> locate(content, item, sources, focus))
                .sorted(Comparator.comparingInt(Finding::startOffset))
                .toList();
        String ruleVersion = chapterDependencyReview
                ? DraftEvidenceReviewTask.CHAPTER_DEPENDENCY_RULE_VERSION : DraftEvidenceReviewTask.RULE_VERSION;
        return new DraftReviewReport(draft.getDraftId(), draft.getCurrentVersionNo(), ruleVersion, fingerprint, findings);
    }

    private String evidenceFingerprint(List<Evidence> ordered) {
        try {
            byte[] snapshot = JsonUtil.toJsonString(ordered).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(snapshot));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("无法计算审稿资料指纹", ex);
        }
    }

    private Map<String, Evidence> indexEvidence(List<Evidence> entries) {
        Map<String, Evidence> sources = new HashMap<>();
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

    static Finding locate(String content, ClaimAssessment item, Map<String, Evidence> sources, ReviewFocus focus) {
        if (item == null || !StringUtils.hasText(item.claim()) || item.status() == null
                || !StringUtils.hasText(item.explanation()) || item.evidence() == null) {
            throw new IllegalStateException("模型返回的审稿条目缺少断言、状态、说明或资料列表");
        }
        boolean focused = focus != null && focus.revisedClaim().equals(item.claim());
        int offset = focused ? focus.startOffset() : content.indexOf(item.claim());
        if (offset < 0 || !content.startsWith(item.claim(), offset)
                || (!focused && content.indexOf(item.claim(), offset + 1) >= 0)) {
            throw new IllegalStateException("审稿断言无法唯一定位到基准草稿正文");
        }
        if ((item.status() == SupportStatus.MISSING) != item.evidence().isEmpty()) {
            throw new IllegalStateException("审稿状态与引用的资料不一致");
        }
        List<EvidenceReference> references = item.evidence().stream().map(quote -> reference(quote, sources)).toList();
        return new Finding(offset, offset + item.claim().length(), item.claim(), item.status(), item.explanation(), references);
    }

    private static EvidenceReference reference(Quote quote, Map<String, Evidence> sources) {
        Evidence source = quote == null ? null : sources.get(quote.sourceId());
        if (source == null || !StringUtils.hasText(quote.quote())) {
            throw new IllegalStateException("审稿引文无法定位到本次提交的资料摘录");
        }
        int start = source.excerpt().indexOf(quote.quote());
        if (start < 0) {
            throw new IllegalStateException("审稿引文无法定位到本次提交的资料摘录");
        }
        // 模型未提供消歧依据，保留有效引文，但不把重复命中误标为精确位置。
        if (source.excerpt().indexOf(quote.quote(), start + 1) >= 0) {
            return new EvidenceReference(source.sourceId(), source.version(), source.locator(), quote.quote());
        }
        return new EvidenceReference(source.sourceId(), source.version(), source.locator(), quote.quote(),
                start, start + quote.quote().length());
    }
}
