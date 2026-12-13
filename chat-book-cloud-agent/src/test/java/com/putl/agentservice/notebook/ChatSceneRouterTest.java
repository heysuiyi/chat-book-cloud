package com.putl.agentservice.notebook;

import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatSceneRouterTest {

    private final ChatSceneRouter router = new ChatSceneRouter();

    @Test
    void stateUsesExistingSceneAndReadinessWithoutProposingAnAction() {
        SceneDecision decision = router.chatState(
                AgentSessionDO.builder().sceneType(AgentSceneType.EDIT).build(),
                NotebookSummary.builder().draftReadiness(DraftReadiness.READY).build(), true);

        assertEquals(AgentSceneType.EDIT, decision.getCurrentScene());
        assertEquals(AgentSceneType.EDIT, decision.getNextScene());
        assertEquals(AgentAssistantAction.ASK, decision.getAssistantAction());
        assertEquals(DraftReadiness.READY, decision.getDraftReadiness());
    }

    @Test
    void newlyRecordedWritingContextCanUpdateReadiness() {
        NotebookSummary notebook = NotebookSummary.builder()
                .facts(List.of("事实一", "事实二", "事实三"))
                .outline(List.of("开篇", "结尾"))
                .build();
        SceneDecision decision = router.finalizeDecision(router.chatState(null, null, false), notebook, false);

        assertEquals(AgentSceneType.DISCUSS, decision.getCurrentScene());
        assertEquals(AgentSceneType.DRAFT, decision.getNextScene());
        assertEquals(AgentAssistantAction.SUGGEST_DRAFT, decision.getAssistantAction());
        assertEquals(DraftReadiness.READY, decision.getDraftReadiness());
    }
}
