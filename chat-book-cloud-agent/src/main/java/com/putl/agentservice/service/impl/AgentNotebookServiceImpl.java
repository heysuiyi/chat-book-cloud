package com.putl.agentservice.service.impl;

import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.service.AgentNotebookService;
import org.springframework.stereotype.Service;


@Service
public class AgentNotebookServiceImpl implements AgentNotebookService {

    @Override
    public NotebookSummary initializeNotebook(String title, AgentSceneType initialScene) {
        AgentSceneType scene = initialScene == null ? AgentSceneType.DISCUSS : initialScene.toRuntimeScene();
        return NotebookSummary.builder()
                .goal(title)
                .currentScene(scene)
                .draftReadiness(DraftReadiness.NOT_READY)
                .nextSuggestedAction(scene == AgentSceneType.LEARN ? AgentAssistantAction.TEACH : AgentAssistantAction.ASK)
                .summary(scene == AgentSceneType.EDIT
                        ? "会话刚创建，等待明确需要润色、改写或补全的草稿范围。"
                        : "会话刚创建，等待收集主题、论点、知识点和待验证的问题。")
                .build();
    }

}
