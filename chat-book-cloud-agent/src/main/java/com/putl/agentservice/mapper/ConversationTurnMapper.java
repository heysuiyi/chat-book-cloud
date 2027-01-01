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

    @Select("SELECT snapshot FROM agent_harness_conversation WHERE session_id = #{sessionId}")
    String history(int sessionId);

    @Insert("INSERT INTO agent_harness_conversation(session_id, version, snapshot) VALUES(#{session}, #{version}, #{snapshot})")
    int createHistory(@Param("session") int session, @Param("version") long version, @Param("snapshot") String snapshot);

    @Update("""
            UPDATE agent_harness_conversation SET version = #{version}, snapshot = #{snapshot}
            WHERE session_id = #{session} AND version = #{expected}
            """)
    int saveHistory(@Param("session") int session, @Param("expected") long expected,
                    @Param("version") long version, @Param("snapshot") String snapshot);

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

    @Update("""
            UPDATE agent_conversation_turn SET lease_until = NOW() + INTERVAL 3 MINUTE
            WHERE session_id = #{sessionId} AND writer_id = #{writer} AND active = 1 AND lease_until > NOW()
            """)
    int renew(@Param("sessionId") int sessionId, @Param("writer") String writer);

    record Expired(String requestId, Integer editMessageId) {}

    @Select("""
            SELECT request_id, edit_message_id FROM agent_conversation_turn
            WHERE session_id = #{sessionId} AND active = 1 AND (lease_until IS NULL OR lease_until <= NOW())
            FOR UPDATE
            """)
    java.util.List<Expired> expired(int sessionId);

    @Update("UPDATE agent_conversation_turn SET active = 0 WHERE session_id = #{sessionId} AND request_id = #{requestId}")
    void completeEdit(@Param("sessionId") int sessionId, @Param("requestId") String requestId);

    @Delete("DELETE FROM agent_conversation_turn WHERE session_id = #{sessionId} AND request_id = #{requestId}")
    void completeChat(@Param("sessionId") int sessionId, @Param("requestId") String requestId);
}
