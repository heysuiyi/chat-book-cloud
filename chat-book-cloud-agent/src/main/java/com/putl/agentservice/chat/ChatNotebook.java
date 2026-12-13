package com.putl.agentservice.chat;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.NotebookSummaryTask;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.notebook.ChatSceneRouter;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatNotebook {
    private final NotebookSummaryStore summaries;
    private final ChatSceneRouter scenes;
    private final ModelTaskExecutor engine;
    private final NotebookSummaryTask summarize;

    record State(NotebookSummary summary, SceneDecision scene, boolean linked) {}

    State load(AgentSessionDO session) {
        var summary = summaries.getNotebook(session.getId());
        boolean linked = session.getTargetDraftId() != null && session.getTargetDraftId() > 0;
        return new State(summary, scenes.chatState(session, summary, linked), linked);
    }

    SceneDecision refresh(int sessionId, NotebookSummaryTask.Input input, SceneDecision scene,
                          boolean hasDraft, StreamingControl control) {
        NotebookSummary summary = input.notebook();
        try {
            var reply = engine.execute(summarize, input, null, control);
            if (reply != null && reply.getData() != null) summary = reply.getData();
        } catch (StreamingCancelledException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            log.warn("Failed to refresh notebook after chat. sessionId={}", sessionId, failure);
        }
        control.throwIfCancelled();
        var updated = scenes.applyDecision(summary, scene, hasDraft);
        summaries.saveNotebook(sessionId, updated);
        return scenes.finalizeDecision(scene, updated, hasDraft);
    }
}
