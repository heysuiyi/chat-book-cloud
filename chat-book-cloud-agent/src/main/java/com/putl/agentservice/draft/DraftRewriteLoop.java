package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DraftRewriteCandidateTask;
import com.putl.agentservice.client.task.DraftRewriteReviewTask;
import com.putl.agentservice.harness.DraftReviewStages;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Review;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 服务端根据已授权的原稿和检查结果推进改写，模型负责生成与独立评审。
 */
@Component
public class DraftRewriteLoop {

    private static final int MAX_ATTEMPTS = 2;

    private final ModelTaskExecutor engine;
    private final DraftRewriteCandidateTask rewrite;
    private final DraftRewriteReviewTask review;

    public DraftRewriteLoop(ModelTaskExecutor engine, DraftRewriteCandidateTask rewrite, DraftRewriteReviewTask review) {
        this.engine = engine;
        this.rewrite = rewrite;
        this.review = review;
    }

    public ArticleDraftResult rewrite(ArticleDraftResult original, int baseVersionNo, String instruction) {
        var turn = new DraftRewriteTurn(instruction, baseVersionNo, original, null, null);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var input = turn;
            var result = DraftReviewStages.attempt(StreamingControl.noop(), () -> {
                var response = engine.execute(rewrite, input);
                return response == null ? null : response.getData();
            }, candidate -> {
                String issue = DraftCandidates.issue(candidate);
                return issue == null ? new Review(true, List.of()) : new Review(false, List.of(issue));
            }, candidate -> reviewCandidate(new DraftRewriteTurn(instruction, baseVersionNo, original, candidate, null)),
                    Review::accepted);
            if (result.accepted()) return result.candidate();
            // 格式无效的正文既不送审，也不进入下一轮改写。
            turn = new DraftRewriteTurn(instruction, baseVersionNo, original,
                    result.reviewed() ? result.candidate() : null, result.feedback());
        }
        throw new IllegalStateException("改写在允许的次数内未通过校验，请调整指令后重试");
    }

    private Review reviewCandidate(DraftRewriteTurn input) {
        var response = engine.execute(review, input);
        Review observation = response == null ? null : response.getData();
        if (observation == null) {
            throw new IllegalStateException("模型未返回候选校验结果");
        }
        return !observation.passed() && observation.issues().isEmpty()
                ? new Review(false, List.of("重新对照原稿和用户要求，补齐尚未完成的修改"))
                : observation;
    }
}
