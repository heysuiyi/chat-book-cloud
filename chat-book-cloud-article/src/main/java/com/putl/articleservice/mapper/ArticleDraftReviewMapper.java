package com.putl.articleservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftReviewDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ArticleDraftReviewMapper extends BaseMapper<ArticleDraftReviewDO> {
    @Select("""
            SELECT review_id FROM article_draft_review_approval
            WHERE draft_id = #{draftId} AND version_no = #{versionNo} AND approval_id = #{approvalId}
            """)
    String findApprovalReviewId(@Param("draftId") Integer draftId, @Param("versionNo") Integer versionNo,
                                @Param("approvalId") String approvalId);

    @Insert("""
            INSERT INTO article_draft_review_approval(draft_id, version_no, approval_id, review_id)
            VALUES (#{draftId}, #{versionNo}, #{approvalId}, #{reviewId})
            """)
    void recordApproval(@Param("draftId") Integer draftId, @Param("versionNo") Integer versionNo,
                        @Param("approvalId") String approvalId, @Param("reviewId") String reviewId);
}
