package com.putl.agentservice.tool;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolRegistryTest {
    private final ToolRegistry registry = new ToolRegistry();

    @Test
    void limitsTheModelCatalogToResourcesInTheCurrentWorkspace() {
        assertEquals(Set.of("list_article_drafts", "save_writing_plan", "start_article_draft"), names(false, "EMPTY"));
        var draft = names(true, "DRAFT");
        assertTrue(draft.containsAll(Set.of("open_draft_editor", "read_writing_plan", "delete_article_draft", "publish_article_draft")));
        assertFalse(draft.contains("start_article_draft"));
        assertFalse(draft.contains("list_published_articles"));
        var published = names(true, "PUBLISHED");
        assertTrue(published.containsAll(Set.of("list_published_articles", "unpublish_article")));
        assertFalse(published.contains("delete_article_draft"));
        assertFalse(published.contains("open_draft_editor"));
    }

    private Set<String> names(boolean plan, String status) {
        return registry.definitions(new ToolRegistry.Resources(plan, status)).stream()
                .map(ToolRegistry.Definition::name).collect(Collectors.toSet());
    }
}
