package com.putl.articleservice.mapper;

import com.putl.articleservice.controller.vo.ArticleNotInterestedVO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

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

    @Select("SELECT COUNT(*) FROM article_reader_not_interested WHERE user_id = #{userId}")
    long count(@Param("userId") int userId);

    @Select("""
            SELECT feedback.article_id AS articleId, feedback.create_time AS markedAt,
                   public_article.id IS NOT NULL AS available, public_article.title
            FROM article_reader_not_interested feedback
            LEFT JOIN article public_article
                ON public_article.id = feedback.article_id
               AND public_article.status = 2 AND public_article.moderation_id IS NULL
            WHERE feedback.user_id = #{userId}
            ORDER BY feedback.create_time DESC, feedback.article_id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<ArticleNotInterestedVO> selectPage(@Param("userId") int userId, @Param("offset") long offset,
                                           @Param("limit") int limit);
}
