package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.harness.ChatAgent;
import online.putl.harness.ConversationStore;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingResources.DraftState;
import com.putl.agentservice.workspace.WritingTool;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class WritingToolTest {

    @Test
    void limitsTheModelCatalogToResourcesInTheCurrentWorkspace() {
        assertEquals(Set.of("save_writing_plan", "start_article_draft"), names(new WritingResources(false, DraftState.UNBOUND, false)));
        var draft = names(new WritingResources(true, DraftState.DRAFT, true));
        assertTrue(draft.containsAll(Set.of("open_draft_editor", "read_writing_plan", "delete_article_draft", "publish_article_draft")));
        assertFalse(draft.contains("start_article_draft"));
        assertFalse(draft.contains("list_published_articles"));
        assertFalse(draft.contains("update_writing_plan"));
        assertEquals(Set.of("read_writing_plan", "read_article_draft", "unpublish_article"),
                names(new WritingResources(true, DraftState.PUBLISHED, true)));
        assertEquals(Set.of("read_article_draft"),
                names(new WritingResources(false, DraftState.PENDING_REVIEW, true)));
        assertEquals(Set.of("read_article_draft", "open_draft_editor", "publish_article_draft"),
                names(new WritingResources(false, DraftState.UNPUBLISHED, true)));
        assertEquals(Set.of(), names(new WritingResources(false, DraftState.DELETED, true)));
        assertEquals(Set.of(), names(new WritingResources(false, DraftState.UNAVAILABLE, false)));
    }

    @Test
    void catalogIsSortedAndSeparatesUnknownToolsFromUnavailableOnes() {
        var resources = new WritingResources(true, DraftState.DRAFT, true);
        var names = visible(resources);
        assertEquals(names.stream().distinct().sorted().toList(), names);
        assertEquals("此工具当前不可用", assertThrows(IllegalArgumentException.class,
                () -> WritingTool.requireAvailable(null, resources)).getMessage());
        assertEquals("当前会话的资源状态不支持此工具", assertThrows(IllegalArgumentException.class,
                () -> WritingTool.requireAvailable(WritingTool.START_ARTICLE_DRAFT.id(), resources)).getMessage());
    }

    @Test
    void planToolsDistinguishCreationFromReadingAndUpdating() {
        assertEquals(Set.of("read_writing_plan", "update_writing_plan", "start_article_draft"),
                names(new WritingResources(true, DraftState.UNBOUND, false)));
        assertEquals(Set.of("read_writing_plan"), names(new WritingResources(true, DraftState.UNAVAILABLE, false)));
    }

    @Test
    void requiresTheSameResourcesForModelExposureAndToolCalls() {
        var draftWithoutArticle = new WritingResources(false, DraftState.DRAFT, false);

        assertDoesNotThrow(() -> WritingTool.requireAvailable(WritingTool.READ_DRAFT.id(), draftWithoutArticle));
        assertFalse(names(draftWithoutArticle).contains(WritingTool.OPEN_DRAFT_EDITOR.id()));
        assertThrows(IllegalArgumentException.class,
                () -> WritingTool.requireAvailable(WritingTool.OPEN_DRAFT_EDITOR.id(), draftWithoutArticle));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.require("list_article_drafts"));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.require("list_published_articles"));
    }

    @Test
    void publicationRevokesPreviouslyAdvertisedEditingTools() {
        var draft = new WritingResources(true, DraftState.DRAFT, true);
        var published = new WritingResources(true, DraftState.PUBLISHED, true);
        assertTrue(names(draft).contains(WritingTool.OPEN_DRAFT_EDITOR.id()));
        assertFalse(names(published).contains(WritingTool.OPEN_DRAFT_EDITOR.id()));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.requireAvailable(WritingTool.OPEN_DRAFT_EDITOR.id(), published));
        assertEquals(Set.of(), names(null));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.requireAvailable(WritingTool.READ_DRAFT.id(), null));
    }

    private Set<String> names(WritingResources resources) {
        return Set.copyOf(visible(resources));
    }

    private List<String> visible(WritingResources resources) {
        var engine = mock(ModelTaskExecutor.class);
        var task = mock(DiscussionChatTask.class);
        when(engine.execute(eq(task), any(), any(), any())).thenReturn(new AiInvocationResult<>(
                AgentAssistantMessage.builder().messageType("text").content("ok").build(), 1, 1, 1, "test"));
        boolean linked = resources != null && resources.draftState() != DraftState.UNBOUND;
        var request = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, new NotebookSummary(), null, "manual", null);
        var actions = new ChatAgent.Actions(() -> linked ? 7 : null, () -> null, resources, "测试",
                (call, version) -> { throw new AssertionError(); });
        new ChatAgent(engine, task, mock(WebSearch.class)).respond(request, actions, () -> ignored -> {}, StreamingControl.noop());
        var context = ArgumentCaptor.forClass(DiscussionChatTask.Input.class);
        verify(engine).execute(eq(task), context.capture(), any(), any());
        return context.getValue().view().tools().stream().map(tool -> tool.name()).toList();
    }
}
