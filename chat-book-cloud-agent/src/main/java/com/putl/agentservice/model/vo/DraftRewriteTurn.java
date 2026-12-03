package com.putl.agentservice.model.vo;

import java.util.List;

/**
 * 复杂改写的模型输入。原稿属于冻结的基准版本，候选与校验意见来自本次运行。
 *
 * @param instruction 用户的改写要求
 * @param baseVersionNo 运行开始时的草稿基准版本
 * @param original 已获授权的原稿
 * @param candidate 最近一次改写候选，首次生成或候选格式无效时为空
 * @param review 上一次尝试的问题，仅在返工时提供
 */
public record DraftRewriteTurn(String instruction, int baseVersionNo, ArticleDraftResult original,
                               ArticleDraftResult candidate, Review review) {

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
