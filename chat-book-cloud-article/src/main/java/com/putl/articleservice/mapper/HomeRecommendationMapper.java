package com.putl.articleservice.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface HomeRecommendationMapper {

    @Insert("""
        <script>
        INSERT INTO article_home_recommendation_item (recommendation_id, article_id, page_no, page_position)
        VALUES
        <foreach collection="articleIds" item="articleId" index="position" separator=",">
            (#{batchId}, #{articleId}, #{pageNo}, #{position} + 1)
        </foreach>
        </script>
        """)
    void insertReturnedItems(@Param("batchId") String batchId, @Param("pageNo") int pageNo,
                             @Param("articleIds") List<Integer> articleIds);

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
        WHERE recommendation_id = #{batchId} AND article_id = #{articleId} AND qualified_read_at IS NULL
        """)
    void recordQualifiedRead(@Param("batchId") String batchId, @Param("articleId") int articleId);
}
