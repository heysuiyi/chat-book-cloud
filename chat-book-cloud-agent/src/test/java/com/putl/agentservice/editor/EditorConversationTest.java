package com.putl.agentservice.editor;

import com.putl.agentservice.chat.ConversationWindow;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.session.AgentSessionService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EditorConversationTest {

    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final AgentMessageMapper messages = mock(AgentMessageMapper.class);
    private final ConversationWindow window = mock(ConversationWindow.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final EditorConversation conversations = new EditorConversation(plans, mock(AgentSessionMapper.class),
            messages, window, articles, mock(AgentSessionService.class));

    @Test
    void verifiesTheArticleBeforeUsingAnExplicitConversation() {
        when(plans.requireOwnedSession(9, "1")).thenReturn(AgentSessionDO.builder().id(9).userId(1).targetDraftId(6).build());
        when(articles.getDraftDetail(6)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(6).articleId(84).userId(1).build()));

        assertEquals(9, conversations.resolve("1", 84, 9).getId());
        assertThrows(IllegalArgumentException.class, () -> conversations.history("1", 85, 9));
        verifyNoInteractions(messages);
    }

    @Test
    void recordsEditorTurnsInTheSharedConversationAndInvalidatesItsCacheAfterCommit() {
        var response = EditorAssistResponse.builder().reply("这是候选修改。").result("候选段落。").build();
        TransactionSynchronizationManager.initSynchronization();
        try {
            conversations.saveTurn(9, "沿用刚才的写作要求", response, new AiInvocationResult<>(response, 2, 3, 4, "model"));

            var captured = ArgumentCaptor.forClass(AgentMessageDO.class);
            verify(messages, times(2)).insert(captured.capture());
            assertTrue(captured.getAllValues().stream().allMatch(message -> Integer.valueOf(9).equals(message.getSessionId())));
            var context = new AgentMessageAssembler().toArticleMessages(captured.getAllValues());
            assertEquals("沿用刚才的写作要求", context.get(0).getContent());
            assertTrue(context.get(1).getContent().contains("候选段落。"));
            verifyNoInteractions(window);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(window).invalidate(9);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
