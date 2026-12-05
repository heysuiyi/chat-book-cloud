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
            SELECT id, target_draft_id AS targetDraftId
            FROM agent_session
            WHERE id = #{sessionId} AND user_id = #{userId} AND status <> 'DELETED'
            FOR UPDATE
            """)
    LockedSession lockSession(@Param("sessionId") Integer sessionId, @Param("userId") String userId);

    @Insert("INSERT INTO agent_plan_document(session_id, version, markdown) VALUES (#{sessionId}, #{version}, #{markdown})")
    void insert(@Param("sessionId") Integer sessionId, @Param("version") int version, @Param("markdown") String markdown);

    record LockedSession(Integer id, Integer targetDraftId) {
    }
}
