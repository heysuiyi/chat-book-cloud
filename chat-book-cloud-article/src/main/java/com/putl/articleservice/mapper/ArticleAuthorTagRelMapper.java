package com.putl.articleservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.articleservice.mapper.dto.ArticleTagName;
import com.putl.articleservice.mapper.dto.TagRelationCountDTO;
import com.putl.articleservice.mapper.entity.ArticleAuthorTagRelDO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface ArticleAuthorTagRelMapper extends BaseMapper<ArticleAuthorTagRelDO> {

    @Select("""
            <script>
            SELECT r.article_id, t.name AS tag_name
            FROM article_author_tag_rel r
            LEFT JOIN author_tag t ON t.id = r.author_tag_id AND t.status = 'ACTIVE'
            WHERE r.article_id IN
            <foreach collection='articleIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            ORDER BY r.article_id, r.author_tag_id
            </script>
            """)
    List<ArticleTagName> selectArticleTagNames(@Param("articleIds") List<Integer> articleIds);

    default Map<Integer, List<String>> selectArticleTagNameMap(List<Integer> articleIds) {
        return ArticleTagName.groupByArticle(selectArticleTagNames(articleIds));
    }

    @Select("""
            <script>
            SELECT author_tag_id AS tag_id, COUNT(article_id) AS article_count
            FROM article_author_tag_rel
            WHERE author_tag_id IN
            <foreach collection='tagIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            GROUP BY author_tag_id
            </script>
            """)
    List<TagRelationCountDTO> countByAuthorTagIds(@Param("tagIds") List<Integer> tagIds);

    @Delete("DELETE FROM article_author_tag_rel WHERE article_id = #{articleId}")
    void deleteByArticleId(@Param("articleId") Integer articleId);

    @Insert("""
            <script>
            INSERT INTO article_author_tag_rel (article_id, author_tag_id) VALUES
            <foreach collection='list' item='item' separator=','>
              (#{item.articleId}, #{item.authorTagId})
            </foreach>
            </script>
            """)
    void insertBatch(@Param("list") List<ArticleAuthorTagRelDO> relations);
}
