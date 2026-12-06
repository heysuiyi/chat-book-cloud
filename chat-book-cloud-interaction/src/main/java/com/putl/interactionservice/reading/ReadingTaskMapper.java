package com.putl.interactionservice.reading;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface ReadingTaskMapper {
    @Insert("INSERT INTO review_reading_task (comment_id, article_id, status) VALUES (#{commentId}, #{articleId}, 'PENDING')")
    void enqueue(@Param("commentId") int commentId, @Param("articleId") int articleId);

    String CLAIMABLE = "(status = 'PENDING' OR (status = 'RUNNING' AND lease_until <= CURRENT_TIMESTAMP))";

    @Select("SELECT comment_id FROM review_reading_task WHERE " + CLAIMABLE + " ORDER BY comment_id LIMIT 4")
    List<Integer> due();

    @Update("""
            UPDATE review_reading_task SET status = 'RUNNING', lease_token = #{token},
                lease_until = DATE_ADD(CURRENT_TIMESTAMP, INTERVAL 5 MINUTE)
            WHERE comment_id = #{id} AND
            """ + CLAIMABLE)
    int claim(@Param("id") int commentId, @Param("token") String token);

    @Select("""
            SELECT comment_id, article_id, status, lease_token, reply_id, citations
            FROM review_reading_task WHERE comment_id = #{id} FOR UPDATE
            """)
    Task lock(int id);

    @Select("""
            SELECT comment_id, article_id, status, lease_token, reply_id, citations
            FROM review_reading_task WHERE article_id = #{articleId}
            """)
    List<Task> forArticle(int articleId);

    @Update("""
            UPDATE review_reading_task SET status = #{status}, lease_token = NULL, lease_until = NULL
            WHERE comment_id = #{id} AND status = 'RUNNING' AND lease_token = #{token}
            """)
    void stop(@Param("id") int id, @Param("token") String token, @Param("status") String status);

    @Update("""
            UPDATE review_reading_task SET status = 'COMPLETED', lease_token = NULL, lease_until = NULL,
                reply_id = #{replyId}, source_version = #{version}, citations = #{citations}
            WHERE comment_id = #{id} AND status = 'RUNNING' AND lease_token = #{token}
            """)
    int complete(@Param("id") int id, @Param("token") String token, @Param("replyId") int replyId,
                 @Param("version") String version, @Param("citations") String citations);

    @Update("UPDATE review_reading_task SET status = 'PENDING' WHERE comment_id = #{id} AND status = 'FAILED'")
    int retry(int id);

    record Task(int commentId, int articleId, String status, String leaseToken, Integer replyId, String citations) {}
}
