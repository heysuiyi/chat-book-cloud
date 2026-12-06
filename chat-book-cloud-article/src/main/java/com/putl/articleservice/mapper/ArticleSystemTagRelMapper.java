package com.putl.articleservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.articleservice.mapper.dto.ArticleTagName;
import com.putl.articleservice.mapper.dto.TagRelationCountDTO;
import com.putl.articleservice.mapper.entity.ArticleSystemTagRelDO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface ArticleSystemTagRelMapper extends BaseMapper<ArticleSystemTagRelDO> {

    String AFFECTED_ARTICLES = """
            SELECT DISTINCT article_id
            FROM article_author_tag_rel
            WHERE author_tag_id IN
            <foreach collection='authorTagIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            """;

    @Delete("""
            <script>
            DELETE r FROM article_system_tag_rel r
            JOIN (
            """ + AFFECTED_ARTICLES + """
            ) affected ON affected.article_id = r.article_id
            WHERE r.source &lt;&gt; 'ADMIN'
            </script>
            """)
    int deleteAutoByMappedAuthorTagIds(@Param("authorTagIds") List<Integer> authorTagIds);

    @Insert("""
            <script>
            INSERT IGNORE INTO article_system_tag_rel (article_id, system_tag_id, source, confidence)
            SELECT DISTINCT affected.article_id, t.id, 'RULE', 1.00
            FROM (
            """ + AFFECTED_ARTICLES + """
            ) affected
            JOIN article_author_tag_rel r ON r.article_id = affected.article_id
            JOIN author_tag_system_tag_map m ON m.author_tag_id = r.author_tag_id AND m.status = 'ACTIVE'
            JOIN system_tag t ON t.id = m.system_tag_id AND t.status = 'ACTIVE'
            ORDER BY affected.article_id, t.id
            </script>
            """)
    int insertAutoByMappedAuthorTagIds(@Param("authorTagIds") List<Integer> authorTagIds);

    @Insert("""
            INSERT IGNORE INTO article_system_tag_rel (article_id, system_tag_id, source, confidence)
            SELECT DISTINCT relation.article_id, mapping.system_tag_id, 'RULE', 1.00
            FROM author_tag_system_tag_map mapping
            JOIN article_author_tag_rel relation ON relation.author_tag_id = mapping.author_tag_id
            WHERE mapping.system_tag_id = #{systemTagId} AND mapping.status = 'ACTIVE'
            ORDER BY relation.article_id
            """)
    void restoreAutoBySystemTagId(@Param("systemTagId") int systemTagId);

    @Select("""
            <script>
            SELECT r.article_id, t.name AS tag_name
            FROM article_system_tag_rel r
            LEFT JOIN system_tag t ON t.id = r.system_tag_id AND t.status = 'ACTIVE'
            WHERE r.article_id IN
            <foreach collection='articleIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            ORDER BY r.article_id, r.system_tag_id
            </script>
            """)
    List<ArticleTagName> selectArticleTagNames(@Param("articleIds") List<Integer> articleIds);

    default Map<Integer, List<String>> selectArticleTagNameMap(List<Integer> articleIds) {
        return ArticleTagName.groupByArticle(selectArticleTagNames(articleIds));
    }

    @Select("""
            <script>
            SELECT system_tag_id AS tag_id, COUNT(article_id) AS article_count
            FROM article_system_tag_rel
            WHERE system_tag_id IN
            <foreach collection='tagIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            GROUP BY system_tag_id
            </script>
            """)
    List<TagRelationCountDTO> countBySystemTagIds(@Param("tagIds") List<Integer> tagIds);

    @Delete("DELETE FROM article_system_tag_rel WHERE article_id = #{articleId}")
    void deleteByArticleId(@Param("articleId") Integer articleId);

    @Delete("DELETE FROM article_system_tag_rel WHERE article_id = #{articleId} AND source <> 'ADMIN'")
    void deleteAutoByArticleId(@Param("articleId") Integer articleId);

    @Insert("""
            <script>
            INSERT IGNORE INTO article_system_tag_rel (article_id, system_tag_id, source, confidence)
            VALUES
            <foreach collection='list' item='item' separator=','>
              (#{item.articleId}, #{item.systemTagId}, #{item.source}, #{item.confidence})
            </foreach>
            </script>
            """)
    void insertIgnoreBatch(@Param("list") List<ArticleSystemTagRelDO> relations);
}
