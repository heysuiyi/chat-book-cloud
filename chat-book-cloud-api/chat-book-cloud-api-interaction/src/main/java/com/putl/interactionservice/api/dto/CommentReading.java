package com.putl.interactionservice.api.dto;

import java.util.List;

/** Contracts shared by the article, interaction and agent services. */
public final class CommentReading {
    public static final String SNAPSHOT_PATH = "/article/internal/comment-reading";
    public static final String ANSWER_PATH = "/agent/internal/comment-reading";
    public static final String TOKEN_HEADER = "X-Comment-Reading-Token";

    private CommentReading() {}

    public record Snapshot(String version, String title, String text) {}
    public record Evidence(int paragraph, String quote) {}
    public record Question(String title, String question, String parentComment, List<Evidence> evidence) {}
    public record Answer(String answer, List<Integer> citations, Boolean insufficientEvidence) {}
}
