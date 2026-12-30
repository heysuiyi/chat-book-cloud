package com.putl.agentservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("agent_session")
public class AgentSessionDO {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private Integer userId;

    // 只有显式移动会话才更新分组，后台回复不能用旧快照覆盖新的归属。
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer workspaceId;

    private AgentSceneType sceneType;

    private Integer targetArticleId;

    private Integer targetDraftId;

    private String title;

    private AgentSessionStatus status;

    private String notebookSummary;

    private NotebookMode notebookMode;

    private Integer planVersion;

    @JsonIgnore
    private String writingPlan;

    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String model;

    private String promptVersion;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
