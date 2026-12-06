package com.putl.articleservice.mapper;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.mapper.dto.RelatedArticleSignal;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.utils.PageResult;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * [Article]表数据库访问层  文章表
 *
 * @since 2025-01-13 20:46:01
 */
@Mapper
public interface ArticleMapper extends BaseMapper<ArticleDO> {

    @Select("""
            SELECT * FROM article
            WHERE status = 2 AND moderation_id IS NULL
            ORDER BY discovery_published_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<ArticleDO> selectHomeRecommendationCandidates(@Param("limit") int limit);

    @Select("""
            SELECT p.result_status FROM article_publication_approval p
            JOIN article a ON a.id = p.article_id AND a.workspace_draft_id = p.draft_id AND a.user_id = p.user_id
            WHERE p.article_id = #{articleId} AND p.draft_id = #{draftId} AND p.user_id = #{userId}
                AND p.version_no = #{version} AND p.approval_id = #{approvalId}
            """)
    String findPublicationReceipt(@Param("articleId") Integer articleId, @Param("draftId") Integer draftId,
            @Param("userId") Integer userId, @Param("version") Integer version, @Param("approvalId") String approvalId);

    @Insert("""
            INSERT INTO article_publication_approval(article_id, draft_id, user_id, version_no, approval_id, result_status)
            VALUES (#{articleId}, #{draftId}, #{userId}, #{version}, #{approvalId}, #{resultStatus})
            """)
    void recordPublication(@Param("articleId") Integer articleId, @Param("draftId") Integer draftId, @Param("userId") Integer userId,
            @Param("version") Integer version, @Param("approvalId") String approvalId, @Param("resultStatus") String resultStatus);

    Page<ArticleDO> selectPublicFilterPage(Page<ArticleDO> page,
                                           @Param("contentType") Integer contentType,
                                           @Param("category") Integer category,
                                           @Param("categories") List<Integer> categories,
                                           @Param("keyword") String keyword,
                                           @Param("tagName") String tagName);

    List<ArticleDO> selectPublicSearchMatches(@Param("ids") List<Integer> ids,
                                              @Param("contentType") Integer contentType,
                                              @Param("category") Integer category,
                                              @Param("categories") List<Integer> categories,
                                              @Param("tagName") String tagName);

    Page<ArticleDO> selectRelatedPage(Page<ArticleDO> page,
                                     @Param("source") ArticleDO source,
                                     @Param("authorTagNames") List<String> authorTagNames,
                                     @Param("authorTags") List<String> authorTags);

    boolean hasRelatedSystemTags(@Param("articleId") Integer articleId);

    List<RelatedArticleSignal> selectRelatedSignals(@Param("sourceId") Integer sourceId,
                                                    @Param("candidateIds") List<Integer> candidateIds);

    default PageResult<ArticleDO> selectCustomizePage(Page<ArticleDO> page, @Param(Constants.WRAPPER) Wrapper<ArticleDO> queryWrapper) {
        Page<ArticleDO> pageDO = selectPage(page, queryWrapper);
        return new PageResult<>(pageDO.getRecords(), pageDO.getTotal());
    }
}

