package com.putl.articleservice.mapper;

import com.putl.articleservice.controller.vo.FollowedTopicVO;
import com.putl.articleservice.controller.vo.ReaderTopicOptionVO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ReaderTopicFollowMapper {

    @Select("""
            SELECT id FROM system_tag
            WHERE id = #{topicId} AND dimension = 'topic' AND status = 'ACTIVE'
            FOR SHARE
            """)
    Integer lockFollowableTopic(@Param("topicId") int topicId);

    @Insert("""
            INSERT INTO article_reader_topic_follow (user_id, system_tag_id)
            VALUES (#{userId}, #{topicId})
            ON DUPLICATE KEY UPDATE system_tag_id = system_tag_id
            """)
    void add(@Param("userId") int userId, @Param("topicId") int topicId);

    @Delete("""
            DELETE FROM article_reader_topic_follow
            WHERE user_id = #{userId} AND system_tag_id = #{topicId}
            """)
    void remove(@Param("userId") int userId, @Param("topicId") int topicId);

    @Select("""
            SELECT topic.id, topic.code, topic.name
            FROM article_reader_topic_follow follow
            JOIN system_tag topic ON topic.id = follow.system_tag_id
            WHERE follow.user_id = #{userId} AND topic.dimension = 'topic' AND topic.status = 'ACTIVE'
            ORDER BY follow.create_time DESC, follow.system_tag_id DESC
            """)
    List<FollowedTopicVO> listActive(@Param("userId") int userId);

    @Select("""
            SELECT topic.id, topic.name, topic.description, relation.user_id IS NOT NULL AS followed
            FROM system_tag topic
            LEFT JOIN article_reader_topic_follow relation
                ON relation.system_tag_id = topic.id AND relation.user_id = #{userId}
            WHERE topic.dimension = 'topic' AND topic.status = 'ACTIVE'
            ORDER BY topic.sort, topic.id
            """)
    List<ReaderTopicOptionVO> listOptions(@Param("userId") int userId);
}
