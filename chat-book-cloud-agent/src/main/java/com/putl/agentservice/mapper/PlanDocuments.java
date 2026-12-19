package com.putl.agentservice.mapper;

import com.putl.agentservice.notebook.PlanDocumentService.Document;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface PlanDocuments {
    @Select("SELECT version, markdown FROM agent_plan_document WHERE session_id = #{sessionId} ORDER BY version DESC LIMIT 1")
    Document current(@Param("sessionId") Integer sessionId);

    @Select("SELECT version, markdown FROM agent_plan_document WHERE session_id = #{sessionId} AND version = #{version}")
    Document findVersion(@Param("sessionId") Integer sessionId, @Param("version") Integer version);

    @Select("""
            SELECT a.base_version AS baseVersion, d.version, d.markdown
            FROM agent_plan_approval a JOIN agent_plan_document d
                ON d.session_id = a.session_id AND d.version = a.result_version
            WHERE a.session_id = #{sessionId} AND a.approval_id = #{approvalId}
            FOR UPDATE
            """)
    ApprovedSave findApprovedResult(@Param("sessionId") Integer sessionId, @Param("approvalId") String approvalId);

    @Select("""
            SELECT id, target_draft_id AS targetDraftId, target_article_id AS targetArticleId
            FROM agent_session
            WHERE id = #{sessionId} AND user_id = #{userId} AND status <> 'DELETED'
            FOR UPDATE
            """)
    LockedSession lockSession(@Param("sessionId") Integer sessionId, @Param("userId") String userId);

    @Insert("INSERT INTO agent_plan_document(session_id, version, markdown) VALUES (#{sessionId}, #{version}, #{markdown})")
    void insert(@Param("sessionId") Integer sessionId, @Param("version") int version, @Param("markdown") String markdown);

    @Insert("""
            INSERT INTO agent_plan_approval(session_id, approval_id, base_version, result_version)
            VALUES (#{sessionId}, #{approvalId}, #{baseVersion}, #{resultVersion})
            """)
    void insertApproval(@Param("sessionId") Integer sessionId, @Param("approvalId") String approvalId,
                        @Param("baseVersion") int baseVersion, @Param("resultVersion") int resultVersion);

    record ApprovedSave(int baseVersion, int version, String markdown) {
    }

    record LockedSession(Integer id, Integer targetDraftId, Integer targetArticleId) {
    }
}
