package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftFactProposalTask;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.vo.DraftFactProposalReport;
import com.putl.agentservice.model.vo.DraftFactProposalReport.ModelUsage;
import com.putl.agentservice.model.vo.DraftFactProposalReport.Proposal;
import com.putl.agentservice.model.vo.DraftFactProposalReport.Reason;
import com.putl.agentservice.model.vo.DraftFactProposalReport.Rejection;
import com.putl.agentservice.runtime.WritingTask;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.validation.NumericFactAnchor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class DraftFactProposals {

    private final ModelTaskExecutor engine;
    private final DraftFactProposalTask task;

    public DraftFactProposals(ModelTaskExecutor engine, DraftFactProposalTask task) {
        this.engine = engine;
        this.task = task;
    }

    DraftFactProposalReport propose(DraftDetailDTO draft, List<Fact> catalogue) {
        var keys = catalogueKeys(catalogue);
        String markdown = draft.getContent();
        if (!StringUtils.hasText(markdown)) {
            throw new IllegalArgumentException("草稿正文为空，无法提取事实标注");
        }
        var input = ModelTaskContext.builder().currentTitle(draft.getTitle()).currentSummary(draft.getSummary())
                .currentContent(markdown).factCatalogue(List.copyOf(catalogue)).build();
        var invocation = new WritingTask("事实标注提议").run(() -> engine.execute(task, input),
                data -> data == null || data.candidates() == null ? "模型未返回完整的事实标注提议" : null);
        var assessment = invocation.getData();

        Set<Proposal> proposals = new LinkedHashSet<>();
        List<Rejection> rejected = new ArrayList<>();
        int index = 0;
        for (var candidate : assessment.candidates()) {
            int candidateIndex = index++;
            if (candidate == null || !keys.contains(new FactKey(candidate.factId(), candidate.scope(), candidate.unit()))) {
                rejected.add(new Rejection(candidateIndex, Reason.UNKNOWN_FACT));
                continue;
            }
            String quote = candidate.quote();
            int start = StringUtils.hasText(quote) ? markdown.indexOf(quote) : -1;
            if (start < 0) {
                rejected.add(new Rejection(candidateIndex, Reason.QUOTE_NOT_FOUND));
                continue;
            }
            if (markdown.indexOf(quote, start + 1) >= 0) {
                rejected.add(new Rejection(candidateIndex, Reason.QUOTE_AMBIGUOUS));
                continue;
            }
            int end = start + quote.length();
            if (!NumericFactAnchor.isDecimal(candidate.value())
                    || !NumericFactAnchor.containsValue(markdown, start, end, candidate.value())) {
                rejected.add(new Rejection(candidateIndex, Reason.VALUE_NOT_IN_QUOTE));
                continue;
            }
            proposals.add(new Proposal(candidate.factId(), candidate.scope(), candidate.unit(), candidate.value(),
                    draft.getCurrentVersionNo(), start, end, quote));
        }
        return new DraftFactProposalReport(draft.getDraftId(), draft.getCurrentVersionNo(), DraftFactProposalTask.RULE_VERSION,
                proposals.stream().sorted(Comparator.comparingInt(Proposal::startOffset)).toList(), List.copyOf(rejected),
                new ModelUsage(invocation.getModel(), invocation.getTokenInput(), invocation.getTokenOutput(),
                        invocation.getLatencyMs()));
    }

    private Set<FactKey> catalogueKeys(List<Fact> catalogue) {
        if (catalogue == null || catalogue.isEmpty()) {
            throw new IllegalArgumentException("请提供事实目录");
        }
        Set<FactKey> keys = new HashSet<>();
        for (Fact fact : catalogue) {
            if (fact == null || !StringUtils.hasText(fact.factId()) || !StringUtils.hasText(fact.scope())
                    || !StringUtils.hasText(fact.unit()) || !StringUtils.hasText(fact.description())
                    || !keys.add(new FactKey(fact.factId(), fact.scope(), fact.unit()))) {
                throw new IllegalArgumentException("事实目录须提供唯一的事实 ID、口径、单位组合及说明");
            }
        }
        return keys;
    }

    private record FactKey(String factId, String scope, String unit) {
    }
}
