package com.putl.articleservice.api.dto;

public record WorkspaceArticleCommand(Integer articleId, Integer draftId, Integer userId, Integer version, Action action,
                                      String approvalId) {
    public WorkspaceArticleCommand(Integer articleId, Integer draftId, Integer userId, Integer version, Action action) {
        this(articleId, draftId, userId, version, action, null);
    }

    public enum Action {
        PUBLISH, UNPUBLISH, DELETE_DRAFT
    }
}
