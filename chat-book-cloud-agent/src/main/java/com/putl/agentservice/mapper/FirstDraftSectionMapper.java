package com.putl.agentservice.mapper;

import com.putl.agentservice.model.vo.ArticleDraftResult;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 已完成的节不可覆盖，竞争请求在写入后读取同一个结果。 */
public interface FirstDraftSectionMapper {

    @Select("""
            SELECT section_title AS title, section_summary AS summary, markdown AS content
            FROM agent_first_draft_section
            WHERE session_id = #{key.sessionId} AND plan_version = #{key.planVersion}
              AND rule_version = #{key.ruleVersion} AND section_position = #{key.position}
            """)
    ArticleDraftResult find(@Param("key") Key key);

    @Insert("""
            INSERT INTO agent_first_draft_section
                (session_id, plan_version, rule_version, section_position, section_title, section_summary, markdown)
            VALUES (#{key.sessionId}, #{key.planVersion}, #{key.ruleVersion}, #{key.position},
                    #{draft.title}, #{draft.summary}, #{draft.content})
            ON DUPLICATE KEY UPDATE section_position = agent_first_draft_section.section_position
            """)
    void saveIfAbsent(@Param("key") Key key, @Param("draft") ArticleDraftResult draft);

    record Key(int sessionId, int planVersion, String ruleVersion, int position) {
    }
}
