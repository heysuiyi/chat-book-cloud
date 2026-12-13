package com.putl.agentservice.tool;

import com.putl.agentservice.tool.ToolRegistry.DraftState;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolRegistryTest {
    private final ToolRegistry registry = new ToolRegistry();

    @Test
    void limitsTheModelCatalogToResourcesInTheCurrentWorkspace() {
        assertEquals(Set.of("save_writing_plan", "start_article_draft"), names(new Resources(false, DraftState.UNBOUND, false)));
        var draft = names(new Resources(true, DraftState.DRAFT, true));
        assertTrue(draft.containsAll(Set.of("open_draft_editor", "read_writing_plan", "delete_article_draft", "publish_article_draft")));
        assertFalse(draft.contains("start_article_draft"));
        assertFalse(draft.contains("list_published_articles"));
        assertFalse(draft.contains("update_writing_plan"));
        assertEquals(Set.of("read_writing_plan", "read_article_draft", "unpublish_article"),
                names(new Resources(true, DraftState.PUBLISHED, true)));
        assertEquals(Set.of("read_article_draft"),
                names(new Resources(false, DraftState.PENDING_REVIEW, true)));
        assertEquals(Set.of("read_article_draft", "open_draft_editor", "publish_article_draft"),
                names(new Resources(false, DraftState.UNPUBLISHED, true)));
        assertEquals(Set.of(), names(new Resources(false, DraftState.DELETED, true)));
        assertEquals(Set.of(), names(new Resources(false, DraftState.UNAVAILABLE, false)));
    }

    @Test
    void catalogIsSortedAndSeparatesUnknownToolsFromUnavailableOnes() {
        var resources = new Resources(true, DraftState.DRAFT, true);
        var names = registry.definitions(resources).stream().map(ToolRegistry.Definition::name).toList();
        assertEquals(names.stream().distinct().sorted().toList(), names);
        assertFalse(registry.returnsPlanDocument(null));
        assertEquals("此工具当前不可用", assertThrows(IllegalArgumentException.class,
                () -> registry.requireAvailable(null, resources)).getMessage());
        assertEquals("当前会话的资源状态不支持此工具", assertThrows(IllegalArgumentException.class,
                () -> registry.requireAvailable(DraftTools.START_ARTICLE_DRAFT, resources)).getMessage());
    }

    @Test
    void planToolsDistinguishCreationFromReadingAndUpdating() {
        assertEquals(Set.of("read_writing_plan", "update_writing_plan", "start_article_draft"),
                names(new Resources(true, DraftState.UNBOUND, false)));
        assertEquals(Set.of("read_writing_plan"), names(new Resources(true, DraftState.UNAVAILABLE, false)));
    }

    @Test
    void requiresTheSameResourcesForModelExposureAndToolCalls() {
        var draftWithoutArticle = new Resources(false, DraftState.DRAFT, false);

        assertDoesNotThrow(() -> registry.requireAvailable(DraftTools.READ_DRAFT, draftWithoutArticle));
        assertFalse(names(draftWithoutArticle).contains(EditorTools.OPEN_DRAFT_EDITOR));
        assertThrows(IllegalArgumentException.class,
                () -> registry.requireAvailable(EditorTools.OPEN_DRAFT_EDITOR, draftWithoutArticle));
        assertThrows(IllegalArgumentException.class, () -> registry.require("list_article_drafts"));
        assertThrows(IllegalArgumentException.class, () -> registry.require("list_published_articles"));
    }

    @Test
    void publicationRevokesPreviouslyAdvertisedEditingTools() {
        var draft = new Resources(true, DraftState.DRAFT, true);
        var published = new Resources(true, DraftState.PUBLISHED, true);
        assertTrue(names(draft).contains(EditorTools.OPEN_DRAFT_EDITOR));
        assertFalse(names(published).contains(EditorTools.OPEN_DRAFT_EDITOR));
        assertThrows(IllegalArgumentException.class, () -> registry.requireAvailable(EditorTools.OPEN_DRAFT_EDITOR, published));
        assertEquals(Set.of(), names(null));
        assertThrows(IllegalArgumentException.class, () -> registry.requireAvailable(DraftTools.READ_DRAFT, null));
    }

    private Set<String> names(Resources resources) {
        return registry.definitions(resources).stream()
                .map(ToolRegistry.Definition::name).collect(Collectors.toSet());
    }
}
