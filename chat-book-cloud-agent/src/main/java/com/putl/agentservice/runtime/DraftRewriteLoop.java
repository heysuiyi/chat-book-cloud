package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftRewriteReviewTask;
import com.putl.agentservice.client.task.DraftRewriteDecisionTask;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Action;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Decision;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Review;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 受限的文章改写 ReAct Loop。通过模型动作、服务端执行和观察推进任务。
 * 本轮的唯一原稿是调用方提供的授权快照。尝试修改、校验和重写均发生在运行内存中。
 */
@Component
public class DraftRewriteLoop {

    private static final int MAX_ACTIONS = 6;

    private final ModelTaskExecutor engine;
    private final DraftRewriteDecisionTask decide;
    private final DraftRewriteReviewTask review;

    public DraftRewriteLoop(ModelTaskExecutor engine, DraftRewriteDecisionTask decide, DraftRewriteReviewTask review) {
        this.engine = engine;
        this.decide = decide;
        this.review = review;
    }

    /**
     * 读取授权原稿，暂存改写候选并校验约束。校验失败的问题会进入下一轮，
     * 只有当前候选已通过校验且模型选择结束时才返回。
     *
     * @param original 调用方从草稿基准版本读取的原文
     * @param baseVersionNo 与原文绑定的当前草稿版本
     * @param instruction 用户的改写要求
     * @return 已通过校验的可保存候选
     * @throws IllegalStateException 模型动作非法、请求失败或达到步数限制
     */
    public ArticleDraftResult rewrite(ArticleDraftResult original, int baseVersionNo, String instruction) {
        DraftRewriteTurn turn = new DraftRewriteTurn(instruction, baseVersionNo, null, null, null, List.of(Action.READ_DRAFT));
        for (int step = 0; step < MAX_ACTIONS; step++) {
            Decision decision = engine.execute(decide, context(turn, "选择当前改写动作。")).getData();
            if (decision == null || decision.action() == null || !turn.allowedActions().contains(decision.action())) {
                throw new IllegalStateException("模型返回了当前改写阶段不支持的动作");
            }
            switch (decision.action()) {
                case READ_DRAFT -> turn = new DraftRewriteTurn(instruction, baseVersionNo, original, null, null,
                        List.of(Action.REWRITE));
                case REWRITE -> {
                    String invalid = invalidCandidate(decision.draft());
                    turn = invalid == null
                            ? new DraftRewriteTurn(instruction, baseVersionNo, original, decision.draft(), null,
                                List.of(Action.VALIDATE))
                            : new DraftRewriteTurn(instruction, baseVersionNo, original, null,
                                new Review(false, List.of(invalid)), List.of(Action.REWRITE));
                }
                case VALIDATE -> {
                    Review observation = engine.execute(review, context(turn, "独立校验当前候选。")).getData();
                    if (observation == null) {
                        throw new IllegalStateException("模型未返回候选校验结果");
                    }
                    if (!observation.passed() && observation.issues().isEmpty()) {
                        observation = new Review(false, List.of("重新对照原稿和用户要求，补齐尚未完成的修改"));
                    }
                    turn = new DraftRewriteTurn(instruction, baseVersionNo, original, turn.candidate(), observation,
                            List.of(observation.accepted() ? Action.FINISH : Action.REWRITE));
                }
                case FINISH -> {
                    return turn.candidate();
                }
            }
        }
        throw new IllegalStateException("改写在允许的步骤内未完成校验，请调整指令后重试");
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

    private ModelTaskContext context(DraftRewriteTurn turn, String task) {
        return ModelTaskContext.builder().draftEditTurn(turn)
                .runtimeInstructions("当前为写作状态，草稿基准版本已冻结。本轮任务：" + task)
                .build();
    }
}
