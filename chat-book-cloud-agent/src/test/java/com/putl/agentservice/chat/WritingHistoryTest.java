package com.putl.agentservice.chat;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.harness.ChatAgent;
import com.putl.agentservice.mapper.ConversationTurnMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.tool.ToolApprovalService;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.ConversationStore;
import online.putl.harness.model.message.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WritingHistoryTest {
    private final ConversationTurnMapper db = mock(ConversationTurnMapper.class);
    private final ToolApprovalService approvals = mock(ToolApprovalService.class);
    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final DiscussionChatTask task = mock(DiscussionChatTask.class);
    private final ChatAgent agent = new ChatAgent(engine, task, mock(WebSearch.class));
    private final AtomicReference<String> snapshot = new AtomicReference<>();
    private final AtomicInteger proposals = new AtomicInteger();
    private final DraftDetailDTO draft = DraftDetailDTO.builder().draftId(12).currentVersionNo(4)
            .articleId(27).status("DRAFT").content("旧版正文").build();

    @BeforeEach void database() {
        when(db.history(5)).thenAnswer(i -> snapshot.get());
        when(db.createHistory(eq(5), anyLong(), anyString())).thenAnswer(i -> {
            snapshot.set(i.getArgument(2));
            return 1;
        });
        when(db.saveHistory(eq(5), anyLong(), anyLong(), anyString())).thenAnswer(i -> {
            snapshot.set(i.getArgument(3));
            return 1;
        });
    }

    private WritingHistory open() { return new WritingHistory(db, 5); }

    private ChatAgent.Turn submit(WritingHistory store, String prompt, String result) {
        if (result == null) store.begin(List.of());
        var request = new ChatAgent.Request(store, prompt, result, null, null,
                result == null ? "manual" : "full-access", null);
        var actions = new ChatAgent.Actions(() -> 12, () -> draft, WritingResources.forDraft(draft, false),
                prompt, (command, version) -> new DraftProposal("card-" + proposals.incrementAndGet(), command.name(),
                        "提议修改", 5, null), (command, version) -> fail("恢复不能升级写入权限"), false);
        return agent.respond(request, actions, () -> ignored -> {}, StreamingControl.noop());
    }

    private static AiInvocationResult<AgentAssistantMessage> reply(String type, String text) {
        return new AiInvocationResult<>(AgentAssistantMessage.builder().messageType(type).content(text)
                .toolCall(TOOL_CALL.equals(type) ? new AgentAssistantMessage.DraftToolCall("revise_draft", "私有写入参数") : null)
                .build(), 1, 1, 1, "test");
    }

    @Test void resumesAfterReopenNeverReplaysAWriteAndRequestsApprovalForTheNextEdit() {
        var calls = new AtomicInteger();
        when(engine.execute(eq(task), any(), any(), any())).thenAnswer(invocation -> {
            DiscussionChatTask.Input input = invocation.getArgument(1);
            var texts = input.messages().stream().map(AgentMessageDO::getContent).toList();
            return switch (calls.incrementAndGet()) {
                case 1 -> reply(TEXT, "上次回答");
                case 2 -> {
                    assertThat(texts).containsExactly("前一问", "上次回答", "改开头再改标题");
                    yield reply(READ_CURRENT_DRAFT, null);
                }
                case 3 -> reply(TOOL_CALL, null);
                case 4 -> {
                    assertNull(input.view().draft());
                    assertThat(texts).containsExactly("前一问", "上次回答", "改开头再改标题", "开头已改");
                    yield reply(TOOL_CALL, null);
                }
                case 5 -> {
                    assertThat(texts).endsWith("开头已改", "标题已改");
                    yield reply(TEXT, "修改完成");
                }
                default -> throw new AssertionError();
            };
        });
        var store = open();
        submit(store, "前一问", null);
        store.finish(null, 2, null);
        store = open();
        var first = submit(store, "改开头再改标题", null);
        store.finish(null, 4, first.proposal().approvalId());
        assertThat(snapshot.get()).doesNotContain("私有写入参数");
        store = open();
        assertEquals("card-1", store.pending());
        var firstAnswer = (AssistantMessage) store.load().messages().get(1);
        assertEquals(1L, firstAnswer.usage().inputTokens().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> open().requireReady("7", "other", approvals));
        store.requireReady("7", "card-1", approvals);
        draft.setCurrentVersionNo(5);
        var next = submit(store, "不能覆盖原指令", "开头已改");
        store.finish(null, 5, next.proposal().approvalId());
        store = open();
        assertEquals("card-2", store.pending());
        assertEquals("修改完成", submit(store, "ignored", "标题已改").reply().getData().getContent());
        store.finish(null, 6, null);
        assertNull(open().pending());
        assertEquals(2, open().load().receipts().size());
        assertThrows(IllegalArgumentException.class, () -> open().requireReady("7", "card-1", approvals));
        assertEquals(2, proposals.get());
    }

    @Test void settledReceiptSurvivesFailureAndCanResumeOnceWithoutRepeatingItsOperation() {
        when(engine.execute(eq(task), any(), any(), any())).thenReturn(reply(TOOL_CALL, null))
                .thenThrow(new IllegalStateException("断线")).thenReturn(reply(TEXT, "继续"));
        var store = open();
        submit(store, "改开头", null);
        store.finish(null, 2, "card-1");
        assertThrows(IllegalStateException.class, () -> submit(open(), "ignored", "已执行"));
        var retry = open();
        assertEquals(1, retry.load().receipts().size());
        assertThrows(IllegalStateException.class, () -> submit(open(), "ignored", "冲突回执"));
        assertEquals("继续", submit(retry, "ignored", "已执行").reply().getData().getContent());
        retry.finish(null, 3, null);
        assertEquals(1, proposals.get());
        assertEquals(1, open().load().messages().stream().filter(ToolResultMessage.class::isInstance).count());
    }

    @Test void blocksPendingThenAcceptsCancellationWithoutInvokingModel() {
        when(engine.execute(eq(task), any(), any(), any())).thenReturn(reply(TOOL_CALL, null));
        var store = open();
        submit(store, "改开头", null);
        store.finish(null, 2, "card-1");
        when(approvals.read("7", 5, "card-1")).thenReturn(
                new ToolApprovalService.Approval("revise_draft", 5, 4, null, ToolApprovalService.Status.PENDING),
                new ToolApprovalService.Approval("revise_draft", 5, 4, null, ToolApprovalService.Status.DECLINED));
        assertThrows(IllegalArgumentException.class, () -> open().requireReady("7", null, approvals));
        open().requireReady("7", null, approvals);
        assertNull(open().pending());
        verify(engine).execute(eq(task), any(), any(), any());
    }

    @Test void anExpiredApprovalDoesNotAuthorizeAWriteOrPermanentlyBlockItsConversation() {
        when(engine.execute(eq(task), any(), any(), any())).thenReturn(reply(TOOL_CALL, null));
        var store = open();
        submit(store, "改开头", null);
        store.finish(1, 2, "card-1");
        when(approvals.read("7", 5, "card-1")).thenThrow(new IllegalArgumentException("已过期"));
        open().requireReady("7", null, approvals);
        var restored = open();
        assertNull(restored.pending());
        assertTrue(((ToolResultMessage) restored.load().messages().get(2)).isError());
        assertThrows(IllegalArgumentException.class, () -> restored.requireReady("7", "card-1", approvals));
        verify(engine).execute(eq(task), any(), any(), any());
    }

    @Test void compactAndBranchRestoreOnlyTheirOwnProjection() {
        var context = new AtomicReference<DiscussionChatTask.Input>();
        when(engine.execute(eq(task), any(), any(), any())).thenAnswer(call -> {
            context.set(call.getArgument(1));
            return reply(TEXT, "回答");
        });
        var store = open();
        for (int i = 1; i <= 17; i++) {
            submit(store, "问题" + i, null);
            store.finish(null, 2 * i, null);
        }
        store = open();
        assertThat(store.load().projection().summary().orElseThrow()).contains("问题1").doesNotContain("问题17");
        assertEquals(18, store.load().projection().messages().size());
        assertThat(context.get().messages()).hasSize(18);
        assertThat(context.get().messages().get(0).getContent()).contains("早期对话摘录", "问题1").doesNotContain("问题9");
        assertThat(context.get().messages().get(1).getContent()).isEqualTo("问题9");
        store.rewind("edit", 34);
        submit(store, "另一版", null);
        store.finish(null, 36, null);
        assertThat(ChatAgent.transcript(open())).extracting(AgentMessageDO::getContent).contains("另一版").doesNotContain("问题17");
        open().restore("edit");
        assertThat(ChatAgent.transcript(open())).extracting(AgentMessageDO::getContent).contains("问题17").doesNotContain("另一版");
    }

    @Test void aNewSessionCanOnlySeedFromTheSelectedActiveBranch() {
        when(engine.execute(eq(task), any(), any(), any())).thenReturn(reply(TEXT, "回答"));
        var store = open();
        submit(store, "问题1", null);
        store.finish(1, 2, null);
        submit(store, "问题2", null);
        store.finish(3, 4, null);
        store.rewind("edit", 4);
        submit(store, "修改后", null);
        store.finish(5, 6, null);
        var rows = java.util.stream.IntStream.rangeClosed(1, 6).mapToObj(i -> AgentMessageDO.builder().id(i).build()).toList();
        assertThat(open().branch(2, rows)).extracting(AgentMessageDO::getId).containsExactly(1, 2);
        assertThrows(IllegalArgumentException.class, () -> open().branch(4, rows));
        assertThat(open().branch(6, rows)).extracting(AgentMessageDO::getId).containsExactly(1, 2, 5, 6);
        assertEquals(6, open().lastReply());
    }

    @Test void rejectsAStaleWriter() {
        var store = open();
        try (var writer = store.acquire()) {
            assertThrows(IllegalStateException.class, store::acquire);
            var change = ConversationStore.Change.append(List.of(UserMessage.text("hi")));
            writer.commit(0, change);
            assertThrows(java.util.ConcurrentModificationException.class, () -> writer.commit(0, change));
        }
    }
}
