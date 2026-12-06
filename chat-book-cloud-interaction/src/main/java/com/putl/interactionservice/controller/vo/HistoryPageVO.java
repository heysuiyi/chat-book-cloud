package com.putl.interactionservice.controller.vo;

import com.putl.articleservice.api.dto.ArticleListVO;

import java.util.List;

public record HistoryPageVO(List<ArticleListVO> items, boolean hasMore) {}
