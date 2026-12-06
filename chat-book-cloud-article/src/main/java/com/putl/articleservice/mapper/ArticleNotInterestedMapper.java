package com.putl.articleservice.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ArticleNotInterestedMapper {

    @Select("""
            SELECT id FROM article
            WHERE id = #{articleId} AND status = 2 AND moderation_id IS NULL
            FOR SHARE
            """)
    Integer lockPublicArticle(@Param("articleId") int articleId);

    @Insert("""
            INSERT INTO article_reader_not_interested (user_id, article_id)
            VALUES (#{userId}, #{articleId})
            ON DUPLICATE KEY UPDATE article_id = article_id
            """)
    void save(@Param("userId") int userId, @Param("articleId") int articleId);

    @Delete("""
            DELETE FROM article_reader_not_interested
            WHERE user_id = #{userId} AND article_id = #{articleId}
            """)
    void remove(@Param("userId") int userId, @Param("articleId") int articleId);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM article_reader_not_interested
                WHERE user_id = #{userId} AND article_id = #{articleId}
            )
            """)
    boolean contains(@Param("userId") int userId, @Param("articleId") int articleId);
}
