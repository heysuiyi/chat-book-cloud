package com.putl.agentservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AgentSessionMapper extends BaseMapper<AgentSessionDO> {

    @Select("""
            SELECT DISTINCT target_article_id FROM agent_session
            WHERE user_id = #{userId} AND status <> 'DELETED' AND target_article_id IS NOT NULL
              AND title LIKE CONCAT('%', #{keyword}, '%')
            """)
    List<Integer> matchingArticles(@Param("userId") int userId, @Param("keyword") String keyword);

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
