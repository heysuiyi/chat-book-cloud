package com.putl.agentservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AgentMessageMapper extends BaseMapper<AgentMessageDO> {

    @Select("""
            SELECT id, role, message_type, content, payload FROM agent_message
            WHERE session_id = #{session} AND archived_by IS NULL AND id > #{after}
            ORDER BY id ASC
            """)
    List<AgentMessageDO> since(@Param("session") int session, @Param("after") int after);

    @Select("""
            <script>
            SELECT id, session_id, role, message_type, content, payload, token_input, token_output, latency_ms, create_time
            FROM (
                SELECT id, session_id, role, message_type, content, payload, token_input, token_output, latency_ms, create_time
                FROM agent_message
                WHERE session_id = #{sessionId} AND archived_by IS NULL
                ORDER BY id DESC
                LIMIT #{limit}
            ) recent_messages
            ORDER BY id ASC
            </script>
            """)
    List<AgentMessageDO> selectRecentMessages(@Param("sessionId") Integer sessionId, @Param("limit") int limit);

    @Select("""
            SELECT m.id, m.payload FROM agent_message m JOIN agent_session s ON s.id = m.session_id
            WHERE m.session_id = #{sessionId} AND s.user_id = #{userId}
              AND m.archived_by IS NULL AND m.message_type = 'tool_approval'
              AND JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(m.payload), m.payload, NULL), '$.approvalId')) = #{approvalId}
            ORDER BY m.id DESC LIMIT 1
            """)
    AgentMessageDO selectApprovalMessage(@Param("userId") String userId, @Param("sessionId") Integer sessionId,
                                         @Param("approvalId") String approvalId);

    @Update("""
            UPDATE agent_message SET archived_by = #{requestId}
            WHERE session_id = #{sessionId} AND archived_by IS NULL AND id IN (#{userId}, #{replyId})
            """)
    int archiveTail(@Param("sessionId") int sessionId, @Param("requestId") String requestId,
                    @Param("userId") int userMessageId, @Param("replyId") int replyId);

    @Update("UPDATE agent_message SET archived_by = NULL WHERE session_id = #{sessionId} AND archived_by = #{requestId}")
    int restoreTail(@Param("sessionId") int sessionId, @Param("requestId") String requestId);

    @Update("UPDATE agent_message SET archived_by = #{requestId} WHERE session_id = #{sessionId} AND id = #{id} AND archived_by IS NULL")
    int archiveMessage(@Param("sessionId") int sessionId, @Param("requestId") String requestId, @Param("id") int id);

    @Update("UPDATE agent_message SET payload = #{payload} WHERE id = #{id} AND BINARY payload = BINARY #{previous}")
    int replaceActivityPayload(@Param("id") Integer id, @Param("previous") String previous, @Param("payload") String payload);
}
