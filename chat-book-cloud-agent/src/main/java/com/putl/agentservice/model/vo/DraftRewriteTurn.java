package com.putl.agentservice.model.vo;

import java.util.List;

/**
 * 复杂改写循环的单轮观察。原稿和候选均为当前运行的数据，
 * 可用动作由运行时根据已执行步骤生成。
 *
 * @param instruction 用户的改写要求
 * @param baseVersionNo 运行开始时的草稿基准版本
 * @param original READ_DRAFT 返回的原稿，读取前为空
 * @param candidate 最近一次 REWRITE 暂存的候选
 * @param review 针对当前候选的校验结果；重新改写时清除
 * @param allowedActions 该轮允许提议的动作
 */
public record DraftRewriteTurn(String instruction, int baseVersionNo, ArticleDraftResult original,
                            ArticleDraftResult candidate, Review review, List<Action> allowedActions) {

    /** 本轮可由模型选择的封闭动作集合。动作在服务端执行。 */
    public enum Action {
        READ_DRAFT,
        REWRITE,
        VALIDATE,
        FINISH
    }

    /**
     * 模型提出的动作。
     *
     * @param action 必须属于本轮允许动作
     * @param draft 仅 REWRITE 需要提供完整候选；由运行时暂存
     */
    public record Decision(Action action, ArticleDraftResult draft) {
    }

    /**
     * 对当前候选的校验观察。
     *
     * @param passed 校验是否通过
     * @param issues 可重新改写的问题，失败时应提供
     */
    public record Review(boolean passed, List<String> issues) {
        public Review {
            issues = issues == null ? List.of() : List.copyOf(issues);
        }

        public boolean accepted() {
            return passed && issues.isEmpty();
        }
    }
}
