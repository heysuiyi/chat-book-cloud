package com.putl.agentservice.chat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.ConversationTurnMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConversationTurnsTest {
    private final AgentSessionMapper sessions = mock(AgentSessionMapper.class);
    private final AgentMessageMapper messages = mock(AgentMessageMapper.class);
    private final ConversationTurnMapper turns = mock(ConversationTurnMapper.class);
    private final ConversationTurns service = new ConversationTurns(sessions, messages, turns, mock(com.putl.agentservice.tool.ToolApprovalService.class));

    @org.junit.jupiter.api.BeforeEach
    void allowRenewal() {
        when(turns.renew(eq(42), any())).thenReturn(1);
    }

    @Test
    void archivesOnlyTheCompletedPlainTailAndKeepsThePrefix() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).build());
        when(messages.selectRecentMessages(42, 2)).thenReturn(List.of(user(), reply("text")));
        when(messages.archiveTail(42, "edit-1", 12, 13)).thenReturn(2);
        when(messages.insert(any(AgentMessageDO.class))).thenAnswer(call -> {
            AgentMessageDO replacement = call.getArgument(0);
            replacement.setId(14);
            return 1;
        });

        var turn = service.begin("8", request());
        assertEquals(14, turn.replacement().getId());
        assertEquals("新的问题", turn.replacement().getContent());
        verify(turns).start(eq(42), eq("edit-1"), eq(14), any());
        when(messages.selectRecentMessages(42, 1)).thenReturn(List.of(turn.replacement()));
        assertTrue(service.finish(turn, false));
        verify(messages).restoreTail(42, "edit-1");
        verify(messages).archiveMessage(42, "edit-1", 14);
        verify(turns).completeEdit(42, "edit-1");
    }

    @Test
    void replacesOnlyTheUnansweredQuestionAfterReloadAndRestoresItOnFailure() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).targetDraftId(8).build());
        var request = request();
        request.setExpectedReplyId(null);
        when(messages.selectRecentMessages(42, 1)).thenReturn(List.of(user()));
        when(messages.archiveMessage(42, "edit-1", 12)).thenReturn(1);
        when(messages.insert(any(AgentMessageDO.class))).thenAnswer(call -> {
            call.getArgument(0, AgentMessageDO.class).setId(14);
            return 1;
        });

        var turn = service.begin("8", request);
        assertEquals("新的问题", turn.replacement().getContent());
        verify(turns).start(eq(42), eq("edit-1"), eq(14), any());
        when(messages.selectRecentMessages(42, 1)).thenReturn(List.of(turn.replacement()));
        assertTrue(service.finish(turn, false));
        verify(messages).restoreTail(42, "edit-1");
        verify(messages).archiveMessage(42, "edit-1", 14);
    }

    @Test
    void matchesAnInterruptedQuestionByRequestIdBeforeACompletionWasDelivered() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).build());
        var request = request();
        request.setReplaceMessageId(null);
        request.setExpectedReplyId(null);
        request.setReplaceRequestId("original");
        var question = user();
        question.setPayload("{\"requestId\":\"original\"}");
        when(messages.selectRecentMessages(42, 1)).thenReturn(List.of(question));
        when(messages.archiveMessage(42, "edit-1", 12)).thenReturn(1);
        when(messages.insert(any(AgentMessageDO.class))).thenAnswer(call -> {
            call.getArgument(0, AgentMessageDO.class).setId(14);
            return 1;
        });

        var turn = service.begin("8", request);
        verify(turns).start(eq(42), eq("edit-1"), eq(14), any());
        service.finish(turn, true);
        verify(turns).completeEdit(42, "edit-1");
        verify(messages, never()).restoreTail(42, "edit-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"stale", "form", "answered", "tool"})
    void neverReplacesAnotherTurnOrAnActionWhenRetryingAnInterruptedRequest(String kind) {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).build());
        var request = request();
        request.setReplaceMessageId(null);
        request.setExpectedReplyId(null);
        request.setReplaceRequestId("original");
        var last = switch (kind) {
            case "answered" -> reply("text");
            case "tool" -> reply("tool_approval");
            default -> user();
        };
        last.setPayload(switch (kind) {
            case "stale" -> "{\"requestId\":\"another\"}";
            case "form" -> "{\"requestId\":\"original\",\"interactionResponse\":{}}";
            default -> "{\"requestId\":\"original\"}";
        });
        when(messages.selectRecentMessages(42, 1)).thenReturn(List.of(last));
        assertThrows(IllegalArgumentException.class, () -> service.begin("8", request));
        verify(messages, never()).insert(any(AgentMessageDO.class));
        verify(messages, never()).archiveMessage(42, "edit-1", last.getId());
    }

    @Test
    void linkedArticleRequiresADirectReplyExplicitlyPointingToTheQuestion() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).targetArticleId(7).build());
        var answer = reply("text");
        when(messages.selectRecentMessages(42, 2)).thenReturn(List.of(user(), answer));
        assertThrows(IllegalArgumentException.class, () -> service.begin("8", request()));
        answer.setPayload("{\"directReply\":true,\"replyToMessageId\":11}");
        assertThrows(IllegalArgumentException.class, () -> service.begin("8", request()));

        answer.setPayload("{\"directReply\":true,\"replyToMessageId\":12}");
        when(messages.archiveTail(42, "edit-1", 12, 13)).thenReturn(2);
        assertEquals("新的问题", service.begin("8", request()).replacement().getContent());
    }

    @Test
    void editedQuestionAllowsTwoThousandCharactersAndRejectsLongerInputBeforeArchiving() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).build());
        var question = request();
        question.setContent("文".repeat(2001));
        assertThrows(IllegalArgumentException.class, () -> service.begin("8", question));
        verifyNoInteractions(messages);

        question.setContent("文".repeat(2000));
        when(messages.selectRecentMessages(42, 2)).thenReturn(List.of(user(), reply("text")));
        when(messages.archiveTail(42, "edit-1", 12, 13)).thenReturn(2);
        when(messages.insert(any(AgentMessageDO.class))).thenAnswer(call -> {
            call.getArgument(0, AgentMessageDO.class).setId(14);
            return 1;
        });
        assertEquals(question.getContent(), service.begin("8", question).replacement().getContent());
    }

    @Test
    void activeOrRepeatedEditIsRejectedBeforeReadingTheTail() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).build());
        when(turns.countConflictingTurns(42)).thenReturn(1, 0);
        when(turns.countRequest(42, "edit-1")).thenReturn(1);

        assertThrows(IllegalArgumentException.class, () -> service.begin("8", request()));
        assertThrows(IllegalArgumentException.class, () -> service.begin("8", request()));
        verifyNoInteractions(messages);
    }

    @Test
    void staleReplyOrToolApprovalCannotBeReplaced() {
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).build());
        when(messages.selectRecentMessages(42, 2)).thenReturn(List.of(user(), reply("tool_approval")), List.of(user(), reply("text")));

        assertThrows(IllegalArgumentException.class, () -> service.begin("8", request()));
        var stale = request();
        stale.setExpectedReplyId(11);
        assertThrows(IllegalArgumentException.class, () -> service.begin("8", stale));
        verify(turns, never()).start(eq(42), eq("edit-1"), eq(12), any());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "WRITING_CHECKPOINT_MYSQL_URL", matches = ".+")
    void mysqlKeepsTheSamePrefixAndRestoresTheOriginalPair() throws Exception {
        var datasource = new DriverManagerDataSource(System.getenv("WRITING_CHECKPOINT_MYSQL_URL"),
                System.getenv("WRITING_CHECKPOINT_MYSQL_USER"), System.getenv("WRITING_CHECKPOINT_MYSQL_PASSWORD"));
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-agent-message-edit.sql"),
                new ClassPathResource("db/migrate-harness-conversation.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(new MybatisConfiguration());
        factory.setDataSource(datasource);
        var sqlSessionFactory = factory.getObject();
        sqlSessionFactory.getConfiguration().addMapper(AgentSessionMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(AgentMessageMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(ConversationTurnMapper.class);
        var template = new SqlSessionTemplate(sqlSessionFactory);
        var sessionMapper = template.getMapper(AgentSessionMapper.class);
        var messageMapper = template.getMapper(AgentMessageMapper.class);
        var session = AgentSessionDO.builder().userId(8)
                .sceneType(com.putl.agentservice.enums.AgentSceneType.DISCUSS).build();
        sessionMapper.insert(session);
        int sessionId = session.getId();

        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Transactions.class);
            context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(datasource));
            context.registerBean(ConversationTurns.class, () -> new ConversationTurns(sessionMapper, messageMapper,
                    template.getMapper(ConversationTurnMapper.class), mock(com.putl.agentservice.tool.ToolApprovalService.class)));
            context.refresh();
            var editing = context.getBean(ConversationTurns.class);

            var prefix = user();
            prefix.setContent("共同前缀");
            var previousUser = user();
            var previousReply = reply("text");
            for (var message : List.of(prefix, previousUser, previousReply)) {
                message.setId(null);
                message.setSessionId(sessionId);
                messageMapper.insert(message);
            }
            var mapper = template.getMapper(ConversationTurnMapper.class);
            var original = new WritingHistory(mapper, sessionId);
            original.begin(List.of(prefix));
            try (var writer = original.acquire()) {
                writer.commit(original.load().version(), online.putl.harness.ConversationStore.Change.append(List.of(
                        online.putl.harness.model.message.UserMessage.text(previousUser.getContent()),
                        online.putl.harness.model.message.AssistantMessage.text("原回答"))));
            }
            original.finish(previousUser.getId(), previousReply.getId(), null);
            mapper.start(sessionId, "interrupted", null, "old-worker");
            new JdbcTemplate(datasource).update("UPDATE agent_conversation_turn SET lease_until = NOW() - INTERVAL 1 SECOND WHERE session_id = ?", sessionId);
            assertEquals(0, mapper.renew(sessionId, "old-worker"));
            var request = request();
            request.setSessionId(sessionId);
            request.setReplaceMessageId(previousUser.getId());
            request.setExpectedReplyId(previousReply.getId());
            var turn = editing.begin("8", request);
            assertEquals(0, mapper.countRequest(sessionId, "interrupted"));
            editing.watch(turn);
            editing.renewWriters();

            assertEquals(List.of("共同前缀", "新的问题"), messageMapper.selectRecentMessages(sessionId, 5).stream()
                    .map(AgentMessageDO::getContent).toList());
            assertThrows(IllegalArgumentException.class, () -> editing.begin("8", request));
            var newReply = reply("text");
            newReply.setId(null);
            newReply.setSessionId(sessionId);
            messageMapper.insert(newReply);
            var edited = turn.history();
            edited.begin(List.of());
            try (var writer = edited.acquire()) {
                writer.commit(edited.load().version(), online.putl.harness.ConversationStore.Change.append(List.of(
                        online.putl.harness.model.message.UserMessage.text("新的问题"),
                        online.putl.harness.model.message.AssistantMessage.text("新回答"))));
            }
            edited.finish(turn.replacement().getId(), newReply.getId(), null);
            assertEquals(edited.load(), new WritingHistory(mapper, sessionId).load());
            assertThrows(IllegalStateException.class, () -> original.finish(previousUser.getId(), previousReply.getId(), null));
            editing.finish(turn, true);
            assertThrows(IllegalArgumentException.class, () -> editing.begin("8", request));

            request.setReplaceMessageId(turn.replacement().getId());
            request.setExpectedReplyId(newReply.getId());
            editing.restore("8", request);
            assertEquals("原回答", ((online.putl.harness.model.message.AssistantMessage)
                    new WritingHistory(mapper, sessionId).load().messages().get(2)).text());
            assertEquals(List.of(prefix.getId(), previousUser.getId(), previousReply.getId()),
                    messageMapper.selectRecentMessages(sessionId, 5).stream().map(AgentMessageDO::getId).toList());
        } finally {
            var sql = new JdbcTemplate(datasource);
            sql.update("DELETE FROM agent_harness_conversation WHERE session_id = ?", sessionId);
            sql.update("DELETE FROM agent_conversation_turn WHERE session_id = ?", sessionId);
            sql.update("DELETE FROM agent_message WHERE session_id = ?", sessionId);
            sql.update("DELETE FROM agent_session WHERE id = ?", sessionId);
        }
    }

    @EnableTransactionManagement
    static class Transactions {
    }

    private AgentChatRequest request() {
        var request = new AgentChatRequest();
        request.setSessionId(42);
        request.setRequestId("edit-1");
        request.setReplaceMessageId(12);
        request.setExpectedReplyId(13);
        request.setContent("新的问题");
        return request;
    }

    private AgentMessageDO user() {
        return AgentMessageDO.builder().id(12).role(AgentMessageRole.USER).messageType("text").content("旧问题").build();
    }

    private AgentMessageDO reply(String type) {
        return AgentMessageDO.builder().id(13).role(AgentMessageRole.ASSISTANT).messageType(type)
                .content("旧回答").payload("{\"directReply\":true}").build();
    }
}
