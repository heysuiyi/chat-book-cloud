package com.putl.articleservice.mapper;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.mapper.dto.FollowedTopicMatch;
import com.putl.articleservice.mapper.dto.RelatedArticleSignal;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.utils.PageResult;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * [Article]表数据库访问层  文章表
 *
 * @since 2025-01-13 20:46:01
 */
@Mapper
public interface ArticleMapper extends BaseMapper<ArticleDO> {

    String EXCLUDE_NOT_INTERESTED = """
            AND NOT EXISTS (
                SELECT 1 FROM article_reader_not_interested feedback
                WHERE feedback.user_id = #{readerId} AND feedback.article_id = candidate.id
            )
            """;

    @Select("""
            <script>
            SELECT candidate.* FROM article candidate
            WHERE candidate.status = 2 AND candidate.moderation_id IS NULL
            <if test="readerId != null">
            """ + EXCLUDE_NOT_INTERESTED + """
            </if>
            ORDER BY candidate.discovery_published_at DESC, candidate.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ArticleDO> selectHomeRecommendationCandidates(@Param("readerId") Integer readerId, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT candidate.* FROM article candidate
            WHERE candidate.status = 2 AND candidate.moderation_id IS NULL
              AND candidate.create_time &gt;= #{since}
              AND candidate.user_id IN
              <foreach collection="authorIds" item="authorId" open="(" separator="," close=")">
                  #{authorId}
              </foreach>
            """ + EXCLUDE_NOT_INTERESTED + """
            ORDER BY candidate.create_time DESC, candidate.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ArticleDO> selectFollowedAuthorCandidates(@Param("readerId") int readerId, @Param("authorIds") List<Integer> authorIds,
                                                   @Param("since") LocalDateTime since, @Param("limit") int limit);

    @Select("""
            SELECT candidate.* FROM article candidate
            WHERE candidate.status = 2 AND candidate.moderation_id IS NULL
              AND candidate.discovery_published_at BETWEEN #{since} AND #{now}
              AND EXISTS (
                  SELECT 1
                  FROM article_reader_topic_follow follow
                  JOIN system_tag topic ON topic.id = follow.system_tag_id
                  JOIN article_system_tag_rel relation ON relation.system_tag_id = topic.id
                  WHERE follow.user_id = #{readerId} AND relation.article_id = candidate.id
                    AND topic.dimension = 'topic' AND topic.status = 'ACTIVE'
              )
            """ + EXCLUDE_NOT_INTERESTED + """
            ORDER BY candidate.discovery_published_at DESC, candidate.id DESC
            LIMIT #{limit}
            """)
    List<ArticleDO> selectFollowedTopicCandidates(@Param("readerId") int readerId, @Param("since") LocalDateTime since,
                                                  @Param("now") LocalDateTime now, @Param("limit") int limit);

    @Select("""
            <script>
            WITH matches AS (
                SELECT relation.article_id, topic.id AS topic_id, topic.code, topic.name,
                       ROW_NUMBER() OVER (PARTITION BY relation.article_id ORDER BY topic.sort, topic.id) AS position
                FROM article_reader_topic_follow follow
                JOIN system_tag topic ON topic.id = follow.system_tag_id
                JOIN article_system_tag_rel relation ON relation.system_tag_id = topic.id
                WHERE follow.user_id = #{userId} AND topic.dimension = 'topic' AND topic.status = 'ACTIVE'
                  AND relation.article_id IN
                  <foreach collection="articleIds" item="articleId" open="(" separator="," close=")">
                      #{articleId}
                  </foreach>
            )
            SELECT article_id AS articleId, topic_id AS topicId, code, name
            FROM matches
            WHERE position &lt;= 2
            ORDER BY article_id, position
            </script>
            """)
    List<FollowedTopicMatch> selectMatchedFollowedTopics(@Param("userId") int userId,
                                                        @Param("articleIds") List<Integer> articleIds);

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

