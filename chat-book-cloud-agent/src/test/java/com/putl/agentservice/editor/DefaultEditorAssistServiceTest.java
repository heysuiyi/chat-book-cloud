package com.putl.agentservice.editor;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.EditorAssistTask;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.EditorAssistRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.PlanDocumentService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultEditorAssistServiceTest {

    @Test
    void retainsWritingHistoryInChatModeAndDiscardsAnyUnexpectedEdit() {
        var tasks = mock(ModelTaskExecutor.class);
        var task = mock(EditorAssistTask.class);
        var conversations = mock(EditorConversation.class);
        var documents = mock(PlanDocumentService.class);
        var service = new DefaultEditorAssistService(tasks, task, conversations, mock(NotebookSummaryStore.class), documents);
        var earlier = AgentMessageDO.builder().sessionId(9).role(AgentMessageRole.USER).content("读者是后端新人").build();
        var request = new EditorAssistRequest();
        request.setSessionId(9);
        request.setArticleId(84);
        request.setMode("EDIT");
        request.setApplyTarget("CHAT_ONLY");
        request.setInstruction("回顾一下我们定的受众");
        when(conversations.openTurn("1", 84, 9, null)).thenReturn(AgentSessionDO.builder().id(9).build());
        when(conversations.recent(9)).thenReturn(List.of(earlier));
        when(documents.current(9, "1")).thenReturn(new PlanDocumentService.Document(1, "# 写作计划"));
        var invocation = new AiInvocationResult<>(EditorAssistResponse.builder()
                .reply("受众是后端新人。").result("不应应用的内容").build(), 1, 1, 1, "model");
        when(tasks.execute(eq(task), any(ModelTaskContext.class))).thenReturn(invocation);

        var response = service.assist("1", request);

        var context = ArgumentCaptor.forClass(ModelTaskContext.class);
        verify(tasks).execute(eq(task), context.capture());
        assertEquals(List.of(earlier), context.getValue().getMessages());
        assertEquals("写作计划", context.getValue().getWritingPlan().goal());
        assertTrue(context.getValue().getInstruction().contains("任务模式: CHAT"));
        assertEquals(9, response.getSessionId());
        assertEquals("", response.getResult());
        verify(conversations).saveTurn(9, request.getInstruction(), response, invocation);
    }
}
