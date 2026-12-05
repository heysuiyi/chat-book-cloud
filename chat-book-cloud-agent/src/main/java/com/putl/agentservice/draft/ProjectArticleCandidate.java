package com.putl.agentservice.draft;

import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.runtime.resource.ProjectReadLoop;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadResult;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class ProjectArticleCandidate {

    private final ProjectReadLoop reads;
    private final WritingAgentRuntime writing;
    private final DraftEvidenceReview review;

    public ProjectArticleCandidate(ProjectReadLoop reads, WritingAgentRuntime writing, DraftEvidenceReview review) {
        this.reads = reads;
        this.writing = writing;
        this.review = review;
    }

    public Result preview(Request request) {
        WritingPlan plan = request.plan();
        if (plan == null || !StringUtils.hasText(plan.goal())) {
            throw new IllegalArgumentException("文章候选需要写作目标");
        }
        long started = System.nanoTime();
        var collection = reads.collect(new ProjectReadLoop.Request(request.projectId(), request.files(),
                "为文章寻找支持关键陈述的证据，目标：" + plan.goal() + "，提纲：" + String.join("；", plan.outline())));
        long collected = elapsedMillis(started);
        if (collection.status() != ProjectReadLoop.Status.COMPLETE) {
            return new Result(collection, List.of(), null, null, new Timings(collected, null, null));
        }

        List<Evidence> evidence = collection.observations().stream()
                .filter(item -> item.excerpt() != null && StringUtils.hasText(item.excerpt().text()))
                .map(ProjectArticleCandidate::evidence)
                .distinct()
                .toList();
        started = System.nanoTime();
        ArticleDraftResult candidate = writing.generateProjectCandidate(plan, evidence);
        long generated = elapsedMillis(started);
        // 预览尚无草稿 ID。复用审稿定位，采用时再由草稿服务分配并核对版本。
        var transientDraft = DraftDetailDTO.builder().title(candidate.getTitle())
                .summary(candidate.getSummary()).content(candidate.getContent()).build();
        started = System.nanoTime();
        DraftReviewReport report = review.review(transientDraft, evidence);
        return new Result(collection, evidence, candidate, report, new Timings(collected, generated, elapsedMillis(started)));
    }

    private static Evidence evidence(ReadResult observation) {
        var excerpt = observation.excerpt();
        String path = observation.path();
        return new Evidence(path + ":" + excerpt.startOffset() + ":" + excerpt.endOffset(), observation.version(),
                path + "#utf16=" + excerpt.startOffset() + "-" + excerpt.endOffset(), excerpt.text());
    }

    private static long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    public record Request(String projectId, List<ProjectFile> files, WritingPlan plan) {
    }

    public record Result(ProjectReadLoop.Result collection, List<Evidence> evidence, ArticleDraftResult candidate,
                         DraftReviewReport review, Timings timings) {
    }

    public record Timings(long collectionMs, Long generationMs, Long reviewMs) {
    }
}
