package com.putl.agentservice.mapper;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AgentWorkspaceMapper {
    record Workspace(int id, String title) {}

    @Data
    class NewWorkspace {
        private final int userId;
        private final String title;
        private Integer id;
    }

    @Select("""
            <script>
            SELECT w.id, w.title FROM agent_workspace w WHERE w.user_id = #{userId}
            <if test="keyword != null">
              AND (w.title LIKE CONCAT('%', #{keyword}, '%') OR EXISTS (
                SELECT 1 FROM agent_session s WHERE s.user_id = w.user_id AND s.workspace_id = w.id
                AND s.status != 'DELETED' AND s.title LIKE CONCAT('%', #{keyword}, '%')
              ))
            </if>
            ORDER BY w.update_time DESC, w.id DESC
            </script>
            """)
    Page<Workspace> page(Page<Workspace> page, @Param("userId") int userId, @Param("keyword") String keyword);

    @Select("SELECT id, title FROM agent_workspace WHERE id = #{id} AND user_id = #{userId}")
    Workspace find(@Param("userId") int userId, @Param("id") int id);

    @Insert("INSERT INTO agent_workspace(user_id, title) VALUES (#{userId}, #{title})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int create(NewWorkspace workspace);

    @Update("UPDATE agent_workspace SET title = #{title} WHERE id = #{id} AND user_id = #{userId}")
    int rename(@Param("userId") int userId, @Param("id") int id, @Param("title") String title);

    @Delete("DELETE FROM agent_workspace WHERE id = #{id} AND user_id = #{userId}")
    int delete(@Param("userId") int userId, @Param("id") int id);

    @Select("SELECT article_id FROM agent_workspace_article WHERE workspace_id = #{id}")
    List<Integer> articles(@Param("id") int id);

    @Insert("""
            INSERT INTO agent_workspace_article(workspace_id, article_id) VALUES (#{id}, #{articleId})
            ON DUPLICATE KEY UPDATE article_id = #{articleId}
            """)
    void link(@Param("id") int id, @Param("articleId") int articleId);

    @Delete("DELETE FROM agent_workspace_article WHERE workspace_id = #{id} AND article_id = #{articleId}")
    void unlink(@Param("id") int id, @Param("articleId") int articleId);
}
