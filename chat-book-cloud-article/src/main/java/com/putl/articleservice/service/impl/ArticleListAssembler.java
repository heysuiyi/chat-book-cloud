package com.putl.articleservice.service.impl;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.SystemTagService;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.interactionservice.api.dto.UserFootListVO;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.UserResult;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

@Slf4j
@Component
@RequiredArgsConstructor
class ArticleListAssembler {
    private final UserClient users;
    private final InteractionClient interactions;
    private final AuthorTagService authorTags;
    private final SystemTagService systemTags;

    List<ArticleListVO> assemble(List<ArticleDO> articles) {
        if (articles == null || articles.isEmpty()) return List.of();

        var userIds = articles.stream().map(ArticleDO::getUserId).filter(Objects::nonNull).distinct().toList();
        var ids = articles.stream().map(ArticleDO::getId).filter(Objects::nonNull).distinct().toList();
        var authors = load("作者", userIds, batch -> index(users.getUsersByIds(batch), UserResult::getId));
        var stats = load("互动统计", ids, batch -> index(interactions.getUserFootListByArticleIds(batch), UserFootListVO::getArticleId));
        var tags = load("作者标签", ids, authorTags::getArticleAuthorTagMap);
        var topics = load("系统标签", ids, systemTags::getArticleSystemTagMap);

        var rows = new ArrayList<ArticleListVO>(articles.size());
        for (ArticleDO article : articles) {
            var id = article.getId();
            var author = article.getUserId() == null ? null : authors.get(article.getUserId());
            var stat = stats.get(id);
            rows.add(ArticleListVO.builder()
                    .id(id).userId(article.getUserId()).userName(article.getUserName())
                    .authorAvatar(author == null ? null : author.getPhoto())
                    .title(article.getTitle()).abstractText(article.getAbstractText()).cover(article.getCover())
                    .category(article.getCategory()).contentType(article.getContentType())
                    .status(article.getStatus() == null ? null : article.getStatus().getStatus())
                    .moderationId(article.getModerationId())
                    .createTime(article.getCreateTime()).updateTime(article.getUpdateTime())
                    .authorTags(id == null ? null : tags.get(id)).systemTags(id == null ? null : topics.get(id))
                    .viewCount(stat == null ? Long.valueOf(0) : stat.getViewCount())
                    .praiseCount(stat == null ? Long.valueOf(0) : stat.getPraiseCount())
                    .commentCount(stat == null ? Long.valueOf(0) : stat.getCommentCount())
                    .collectCount(stat == null ? Long.valueOf(0) : stat.getCollectCount())
                    .build());
        }
        return rows;
    }

    private static <T> Map<Integer, T> index(CommonResult<List<T>> result, Function<T, Integer> key) {
        var rows = new HashMap<Integer, T>();
        if (result != null && result.isSuccess() && result.getData() != null) {
            for (T row : result.getData()) {
                if (row != null && key.apply(row) != null) rows.put(key.apply(row), row);
            }
        }
        return rows;
    }

    private static <T> Map<Integer, T> load(String field, List<Integer> ids,
                                            Function<List<Integer>, Map<Integer, T>> query) {
        if (!ids.isEmpty()) {
            try {
                var result = query.apply(ids);
                if (result != null) return result;
            } catch (Exception e) {
                log.warn("批量获取{}失败, ids: {}", field, ids, e);
            }
        }
        return Collections.emptyMap();
    }
}
