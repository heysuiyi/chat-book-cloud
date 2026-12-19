package com.putl.articleservice.api.dto;

import java.util.List;

public record WorkspaceArticlePage(List<WorkspaceArticleItem> list, long total) {
}
