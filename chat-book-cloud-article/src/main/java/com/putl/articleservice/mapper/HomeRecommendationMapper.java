package com.putl.articleservice.mapper;

import com.putl.articleservice.model.HomeRecommendationPage.Source;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface HomeRecommendationMapper {

    @Insert("""
        <script>
        INSERT INTO article_home_recommendation_item
            (recommendation_id, article_id, surface, source_article_id, explanation, candidate_source, page_no, page_position)
        VALUES
        <foreach collection="items" item="item" index="position" separator=",">
            (#{batchId}, #{item.articleId}, #{surface}, #{sourceArticleId,jdbcType=INTEGER}, #{item.explanation},
             #{item.candidateSource,jdbcType=VARCHAR}, #{pageNo}, #{position} + 1)
        </foreach>
        </script>
        """)
    void insertReturnedItems(@Param("batchId") String batchId, @Param("surface") Surface surface,
                             @Param("sourceArticleId") Integer sourceArticleId, @Param("pageNo") int pageNo,
                             @Param("items") List<ReturnedItem> items);

    @Update("""
        UPDATE article_home_recommendation_item SET impression_at = CURRENT_TIMESTAMP(3)
        WHERE recommendation_id = #{batchId} AND article_id = #{articleId} AND impression_at IS NULL
        """)
    void recordImpression(@Param("batchId") String batchId, @Param("articleId") int articleId);

    @Update("""
        UPDATE article_home_recommendation_item SET clicked_at = CURRENT_TIMESTAMP(3)
        WHERE recommendation_id = #{batchId} AND article_id = #{articleId} AND clicked_at IS NULL
        """)
    void recordClick(@Param("batchId") String batchId, @Param("articleId") int articleId);

    @Update("""
        UPDATE article_home_recommendation_item SET qualified_read_at = CURRENT_TIMESTAMP(3)
        WHERE recommendation_id = #{batchId} AND article_id = #{articleId}
          AND qualified_read_at IS NULL
        """)
    void recordQualifiedRead(@Param("batchId") String batchId, @Param("articleId") int articleId);

    @Select("""
        <script>
        SELECT article_id AS articleId, COUNT(*) AS impressionCount
        FROM article_home_recommendation_item
        WHERE surface = 'HOME' AND returned_at &gt;= #{since}
          AND impression_at IS NOT NULL
          AND article_id IN
          <foreach collection="articleIds" item="articleId" open="(" separator="," close=")">
            #{articleId}
          </foreach>
        GROUP BY article_id
        </script>
        """)
    List<ArticleImpressions> countVisibleImpressions(@Param("articleIds") List<Integer> articleIds,
                                                    @Param("since") LocalDateTime since);

    record ArticleImpressions(int articleId, long impressionCount) {}

    record ReturnedItem(Integer articleId, Explanation explanation, Source candidateSource) {}

    enum Surface { HOME, RELATED_ARTICLE }

    enum Explanation { NONE, TOPIC, TOPIC_AND_TASK }
}
