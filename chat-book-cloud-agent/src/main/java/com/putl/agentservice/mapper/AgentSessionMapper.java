package com.putl.agentservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentSessionMapper extends BaseMapper<AgentSessionDO> {

    /** 只记录实际完成回复的模型，避免覆盖同时更新的计划、分组或稿件关联。 */
    @Update("""
            UPDATE agent_session SET model = LEFT(#{model}, 64), update_time = update_time
            WHERE id = #{sessionId} AND status <> 'DELETED'
            """)
    void recordReplyModel(@Param("sessionId") int sessionId, @Param("model") String model);

    @Update("""
            UPDATE agent_session SET workspace_id = #{workspaceId}, update_time = update_time
            WHERE id = #{sessionId} AND user_id = #{userId} AND status <> 'DELETED'
            """)
    int move(@Param("sessionId") int sessionId, @Param("userId") int userId, @Param("workspaceId") Integer workspaceId);

    @Update("""
            UPDATE agent_session
            SET target_draft_id = #{draftId}, notebook_mode = 'WRITING', scene_type = 'EDIT', update_time = update_time
            WHERE id = #{sessionId} AND user_id = #{userId} AND status <> 'DELETED'
              AND target_article_id = #{articleId} AND target_draft_id IS NULL
            """)
    int completeWorkspaceBinding(@Param("sessionId") int sessionId, @Param("userId") int userId,
                                 @Param("articleId") int articleId, @Param("draftId") int draftId);

    @Select("""
            SELECT session_id, source_session_id, anchor_message_id
            FROM agent_session_branch WHERE user_id = #{userId} AND request_id = #{requestId}
            FOR UPDATE
            """)
    BranchRecord findBranchRequest(@Param("userId") int userId, @Param("requestId") String requestId);

    @Select("""
            SELECT session_id, source_session_id, anchor_message_id
            FROM agent_session_branch WHERE session_id = #{sessionId}
            """)
    BranchRecord findBranchSource(@Param("sessionId") int sessionId);

    @Insert("""
            INSERT INTO agent_session_branch (session_id, source_session_id, anchor_message_id, user_id, request_id)
            VALUES (#{sessionId}, #{sourceSessionId}, #{anchorMessageId}, #{userId}, #{requestId})
            """)
    void insertBranch(@Param("sessionId") int sessionId, @Param("sourceSessionId") int sourceSessionId,
                      @Param("anchorMessageId") int anchorMessageId, @Param("userId") int userId,
                      @Param("requestId") String requestId);

    record BranchRecord(int sessionId, int sourceSessionId, int anchorMessageId) {
    }
}
