package com.putl.interactionservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.interactionservice.controller.vo.UserFootVO;
import com.putl.interactionservice.entity.ArticleStatDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ArticleStatMapper extends BaseMapper<ArticleStatDO> {

    @Select("""
        SELECT article_id,
               view_count,
               praise_count,
               comment_count,
               collect_count
        FROM article_stat
        """)
    List<ArticleStatDO> selectAllForHotRank();

    @Select("""
        SELECT requested.article_id AS articleId,
               requested.user_id AS userId,
               CASE WHEN f.id IS NULL THEN 0 ELSE f.praise_stat END AS praiseStat,
               CASE WHEN f.id IS NULL THEN 0 ELSE f.collection_stat END AS collectStat,
               COALESCE(s.view_count, 0) AS viewCount
        FROM (SELECT CAST(#{articleId,jdbcType=INTEGER} AS SIGNED) AS article_id,
                     CAST(#{userId,jdbcType=INTEGER} AS SIGNED) AS user_id) requested
        LEFT JOIN user_foot f ON f.document_id = requested.article_id
                             AND f.user_id = requested.user_id
                             AND f.document_type = 1
        LEFT JOIN article_stat s ON s.article_id = requested.article_id
        """)
    UserFootVO selectUserFoot(@Param("articleId") Integer articleId, @Param("userId") Integer userId);

    @Select("""
        <script>
        WITH requested AS (
            <foreach collection="articleIds" item="articleId" separator=" UNION ALL ">
                SELECT CAST(#{articleId} AS SIGNED) AS article_id
            </foreach>
        ),
        feet AS (
            SELECT f.document_id,
                   COUNT(*) AS total_count,
                   SUM(CASE WHEN f.read_stat = 1 THEN 1 ELSE 0 END) AS read_count,
                   SUM(CASE WHEN f.praise_stat = 1 THEN 1 ELSE 0 END) AS praise_count,
                   SUM(CASE WHEN f.collection_stat = 1 THEN 1 ELSE 0 END) AS collect_count
            FROM requested q JOIN user_foot f ON f.document_id = q.article_id AND f.document_type = 1
            GROUP BY f.document_id
        ),
        comments AS (
            SELECT r.text_id, COUNT(*) AS comment_count
            FROM requested q JOIN review r ON r.text_id = q.article_id
            GROUP BY r.text_id
        )
        SELECT q.article_id AS articleId,
               COALESCE(NULLIF(f.read_count, 0), f.total_count, 0) AS viewCount,
               COALESCE(f.praise_count, 0) AS praiseCount,
               COALESCE(f.collect_count, 0) AS collectCount,
               COALESCE(c.comment_count, 0) AS commentCount
        FROM requested q
        LEFT JOIN feet f ON f.document_id = q.article_id
        LEFT JOIN comments c ON c.text_id = q.article_id
        ORDER BY q.article_id
        </script>
        """)
    List<ArticleStatDO> aggregateArticleStats(@Param("articleIds") List<Integer> articleIds);

    @Insert("""
        <script>
        INSERT INTO article_stat (article_id, view_count, praise_count, comment_count, collect_count)
        VALUES
        <foreach collection="stats" item="stat" separator=",">
            (#{stat.articleId}, #{stat.viewCount}, #{stat.praiseCount}, #{stat.commentCount}, #{stat.collectCount})
        </foreach>
        ON DUPLICATE KEY UPDATE article_id = article_stat.article_id
        </script>
        """)
    void insertMissingStats(@Param("stats") List<ArticleStatDO> stats);

    @Update("""
        UPDATE article_stat
        SET view_count = CASE WHEN #{views} = 0 THEN view_count ELSE COALESCE(view_count, 0) + #{views} END,
            praise_count = CASE WHEN #{praises} = 0 THEN praise_count
                                ELSE GREATEST(COALESCE(praise_count, 0) + #{praises}, 0) END,
            comment_count = CASE WHEN #{comments} = 0 THEN comment_count ELSE COALESCE(comment_count, 0) + #{comments} END,
            collect_count = CASE WHEN #{collections} = 0 THEN collect_count
                                 ELSE GREATEST(COALESCE(collect_count, 0) + #{collections}, 0) END,
            update_time = NOW()
        WHERE article_id = #{articleId}
        """)
    void changeCounts(@Param("articleId") Integer articleId, @Param("views") int views,
                      @Param("praises") int praises, @Param("comments") int comments,
                      @Param("collections") int collections);
}
