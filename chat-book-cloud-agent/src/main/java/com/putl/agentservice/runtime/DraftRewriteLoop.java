package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DraftRewriteReviewTask;
import com.putl.agentservice.client.task.DraftRewriteCandidateTask;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Review;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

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

    /**
     * 读取授权原稿，暂存改写候选并校验约束。校验失败的问题会进入下一轮，
     * 只有当前候选通过检查时才返回。
     *
     * @param original 调用方从草稿基准版本读取的原文
     * @param baseVersionNo 与原文绑定的当前草稿版本
     * @param instruction 用户的改写要求
     * @return 已通过校验的可保存候选
     * @throws IllegalStateException 模型未返回有效评审，或耗尽尝试次数仍未通过检查
     */
    public ArticleDraftResult rewrite(ArticleDraftResult original, int baseVersionNo, String instruction) {
        var turn = new DraftRewriteTurn(instruction, baseVersionNo, original, null, null);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var input = context(turn);
            var result = DraftReviewStages.attempt(StreamingControl.noop(), () -> {
                var response = engine.execute(rewrite, input);
                return response == null ? null : response.getData();
            }, candidate -> {
                String issue = invalidCandidate(candidate);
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
        var response = engine.execute(review, context(input));
        Review observation = response == null ? null : response.getData();
        if (observation == null) {
            throw new IllegalStateException("模型未返回候选校验结果");
        }
        return !observation.passed() && observation.issues().isEmpty()
                ? new Review(false, List.of("重新对照原稿和用户要求，补齐尚未完成的修改"))
                : observation;
    }

    /**
     * 检查候选的基本存储条件，供单次润色和循环改写共用。
     *
     * @param result 模型生成的完整候选
     * @return 可供调用方展示或反馈给模型的问题，检查通过时为空
     */
    static String invalidCandidate(ArticleDraftResult result) {
        if (result == null || !StringUtils.hasText(result.getTitle()) || !StringUtils.hasText(result.getContent())) {
            return "请返回含有标题和完整正文的候选";
        }
        if (result.getTitle().codePointCount(0, result.getTitle().length()) > 255) {
            return "候选标题不能超过 255 个字符";
        }
        return null;
    }

    private ModelTaskContext context(DraftRewriteTurn turn) {
        return ModelTaskContext.builder().draftEditTurn(turn).build();
    }
}
