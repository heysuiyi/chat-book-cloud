package com.putl.agentservice.tool;

import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.tool.WritingResources.DraftState;
import online.putl.harness.runtime.tool.Tool;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.List;

import static org.mockito.Mockito.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
                () -> WritingTool.requireAvailable(DraftTools.START_ARTICLE_DRAFT, resources)).getMessage());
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

        assertDoesNotThrow(() -> WritingTool.requireAvailable(DraftTools.READ_DRAFT, draftWithoutArticle));
        assertFalse(names(draftWithoutArticle).contains(EditorTools.OPEN_DRAFT_EDITOR));
        assertThrows(IllegalArgumentException.class,
                () -> WritingTool.requireAvailable(EditorTools.OPEN_DRAFT_EDITOR, draftWithoutArticle));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.require("list_article_drafts"));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.require("list_published_articles"));
    }

    @Test
    void publicationRevokesPreviouslyAdvertisedEditingTools() {
        var draft = new WritingResources(true, DraftState.DRAFT, true);
        var published = new WritingResources(true, DraftState.PUBLISHED, true);
        assertTrue(names(draft).contains(EditorTools.OPEN_DRAFT_EDITOR));
        assertFalse(names(published).contains(EditorTools.OPEN_DRAFT_EDITOR));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.requireAvailable(EditorTools.OPEN_DRAFT_EDITOR, published));
        assertEquals(Set.of(), names(null));
        assertThrows(IllegalArgumentException.class, () -> WritingTool.requireAvailable(DraftTools.READ_DRAFT, null));
    }

    private Set<String> names(WritingResources resources) {
        return Set.copyOf(visible(resources));
    }

    private List<String> visible(WritingResources resources) {
        var gateway = mock(ModelTaskGateway.class);
        when(gateway.chat(any(), any(), any())).thenReturn(new AiInvocationResult<>(
                AgentAssistantMessage.builder().messageType("text").content("ok").build(), 1, 1, 1, "test"));
        var runtime = new WritingAgentRuntime(mock(ChatSceneRouter.class), gateway, null);
        boolean linked = resources != null && resources.draftState() != DraftState.UNBOUND;
        runtime.chat(AgentSessionDO.builder().targetDraftId(linked ? 7 : null).build(), List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.CHAT, 0, null), () -> null, null, () -> ignored -> {},
                new WritingAgentRuntime.ChatActions(resources, "测试", call -> { throw new AssertionError(); }),
                StreamingControl.noop());
        var context = ArgumentCaptor.forClass(ModelTaskContext.class);
        verify(gateway).chat(context.capture(), any(), any());
        return context.getValue().getWorkspaceTools().stream().map(Tool.Spec::name).toList();
    }
}
