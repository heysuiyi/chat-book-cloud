package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;

@Component
public class WorkspaceArticleProjection {
    private final ArticleMapper articles;
    private final ArticleInfoMapper contents;

    public WorkspaceArticleProjection(ArticleMapper articles, ArticleInfoMapper contents) {
        this.articles = articles;
        this.contents = contents;
    }

    public ArticleDO find(Integer draftId) {
        return articles.selectOne(Wrappers.<ArticleDO>lambdaQuery().eq(ArticleDO::getWorkspaceDraftId, draftId));
    }

    public Integer attach(ArticleDraftDO draft) {
        var article = ArticleDO.builder().workspaceDraftId(draft.getId()).userId(draft.getUserId())
                .title(limit(draft.getTitle(), 48)).abstractText(limit(draft.getSummary(), 255))
                .articleType("ORIGINAL").creationStatement("AI_ASSISTED").status(ArticleStatus.DRAFT).build();
        articles.insert(article);
        contents.insert(ArticleInfoDO.builder().articleId(article.getId()).userId(draft.getUserId())
                .title(Objects.toString(draft.getTitle(), "")).content(Objects.toString(draft.getContent(), ""))
                .contentFormat("MARKDOWN").build());
        return article.getId();
    }

    public void updateDraft(Integer draftId, String title, String summary, String content) {
        var article = find(draftId);
        if (article == null) return;
        if (articles.update(null, Wrappers.<ArticleDO>lambdaUpdate()
                .eq(ArticleDO::getId, article.getId()).eq(ArticleDO::getStatus, ArticleStatus.DRAFT)
                .set(ArticleDO::getTitle, limit(title, 48)).set(ArticleDO::getAbstractText, limit(summary, 255))
                .set(ArticleDO::getUpdateTime, LocalDateTime.now())) != 1) {
            throw new IllegalArgumentException("文章状态已变化，当前不可修改草稿");
        }
        contents.update(null, Wrappers.<ArticleInfoDO>lambdaUpdate()
                .eq(ArticleInfoDO::getArticleId, article.getId()).set(ArticleInfoDO::getTitle, title)
                .set(ArticleInfoDO::getContent, Objects.toString(content, "")).set(ArticleInfoDO::getContentFormat, "MARKDOWN"));
    }

    private String limit(String text, int size) {
        String value = Objects.toString(text, "");
        return value.substring(0, value.offsetByCodePoints(0, Math.min(size, value.codePointCount(0, value.length()))));
    }
}
