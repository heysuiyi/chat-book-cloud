package com.putl.agentservice.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ConversationTurnMapper {

    @Select("""
            SELECT COUNT(*) FROM agent_conversation_turn
            WHERE session_id = #{sessionId} AND active = 1
              AND (#{editing} = TRUE OR edit_message_id IS NOT NULL)
            """)
    int countConflictingTurns(@Param("sessionId") int sessionId, @Param("editing") boolean editing);

    @Select("SELECT COUNT(*) FROM agent_conversation_turn WHERE session_id = #{sessionId} AND request_id = #{requestId}")
    int countRequest(@Param("sessionId") int sessionId, @Param("requestId") String requestId);

    @Select("""
            SELECT request_id FROM agent_conversation_turn
            WHERE session_id = #{sessionId} AND edit_message_id = #{messageId} AND active = 0
            """)
    String findCompletedEdit(@Param("sessionId") int sessionId, @Param("messageId") int messageId);

    @Insert("""
            INSERT INTO agent_conversation_turn(session_id, request_id, edit_message_id, active)
            VALUES(#{sessionId}, #{requestId}, #{editMessageId}, 1)
            """)
    void start(@Param("sessionId") int sessionId, @Param("requestId") String requestId,
               @Param("editMessageId") Integer editMessageId);

    @Update("UPDATE agent_conversation_turn SET active = 0 WHERE session_id = #{sessionId} AND request_id = #{requestId}")
    void completeEdit(@Param("sessionId") int sessionId, @Param("requestId") String requestId);

    @Delete("DELETE FROM agent_conversation_turn WHERE session_id = #{sessionId} AND request_id = #{requestId}")
    void completeChat(@Param("sessionId") int sessionId, @Param("requestId") String requestId);
}
