package com.putl.agentservice.model.vo;

import java.util.List;

/** 冻结目录和此前的真实读取结果，正文只在读取成功后进入上下文。 */
public record ProjectReadTurn(String instruction, List<String> paths, List<Feedback> observations,
                              int decisionsLeft, int readsLeft, int maxReadsThisTurn) {
    /** 模型回执按轮次和调用 ID 配对，外部取证接口仍只返回读取结果。 */
    public record Feedback(int turn, String callId, ReadResult result) {
    }

    public record Decision(Action action, Selection read, List<Selection> reads) {
        public Decision {
            if (reads != null) reads = List.copyOf(reads);
        }

        public Decision(Action action, Selection read) {
            this(action, read, null);
        }
    }

    public record Selection(String path, String expectedVersion, Integer startOffset, Integer endOffset) {
    }

    public enum Action {
        READ, FINISH, INSUFFICIENT
    }

    public record ReadResult(Status status, String projectId, String path, ResourceType type, String version,
                             Excerpt excerpt, List<RuleReference> rules) {
    }

    public record Excerpt(int startOffset, int endOffset, String text) {
    }

    /** scope 是包含约定的目录前缀，空串表示项目根。 */
    public record RuleReference(String path, String scope, String version) {
    }

    public enum Status {
        FOUND, PARTIAL, MISSING, CHANGED
    }

    public enum ResourceType {
        VUE, MARKDOWN, TEXT
    }
}
