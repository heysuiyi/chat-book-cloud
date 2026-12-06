package com.putl.agentservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentSessionMapper extends BaseMapper<AgentSessionDO> {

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
