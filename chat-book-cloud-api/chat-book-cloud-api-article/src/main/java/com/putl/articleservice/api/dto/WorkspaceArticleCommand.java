package com.putl.articleservice.api.dto;

public record WorkspaceArticleCommand(Integer articleId, Integer draftId, Integer userId, Integer version, Action action) {
    public enum Action {
        PUBLISH, UNPUBLISH, DELETE_DRAFT
    }
}
