package com.putl.articleservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.articleservice.mapper.entity.ArticleModerationRevisionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ArticleModerationRevisionMapper extends BaseMapper<ArticleModerationRevisionDO> {
    @Select("""
            <script>
            SELECT r.id, r.moderation_id, r.submission_reason, r.submitted_at, r.approved, r.review_reason, r.reviewed_at
            FROM article_moderation_revision r
            JOIN (
                SELECT MAX(id) AS id FROM article_moderation_revision WHERE moderation_id IN
                <foreach collection="list" item="id" open="(" separator="," close=")">#{id}</foreach>
                GROUP BY moderation_id
            ) latest ON latest.id = r.id
            </script>
            """)
    List<ArticleModerationRevisionDO> findLatestSummaries(List<Integer> moderationIds);
}
