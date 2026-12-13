package com.putl.agentservice.runtime.resource;

import com.putl.agentservice.api.http.ProjectResourceController;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadRequest;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.RuleReference;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.Status;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectResourceReaderTest {

    private static final String VUE_PATH = "web/components/Panel.vue";
    private static final String VUE_TEXT = "🧪<template />";
    private final ProjectResourceReader reader = new ProjectResourceReader();

    @Test
    void returnsPinnedExcerptAndNearestRulesThroughHttp() throws Exception {
        var request = new ReadRequest("demo", List.of(
                new ProjectFile("AGENTS.md", "根约定"),
                new ProjectFile("web/AGENTS.md", "前端约定"),
                new ProjectFile("web/components/AGENTS.md", "组件约定"),
                new ProjectFile("web/components/CLAUDE.md", "组件补充约定"),
                new ProjectFile("server/AGENTS.md", "后端约定"),
                new ProjectFile(VUE_PATH, VUE_TEXT)), VUE_PATH, null, 2, VUE_TEXT.length());

        MockMvcBuilders.standaloneSetup(new ProjectResourceController(reader, mock(ProjectReadLoop.class))).build()
                .perform(post("/agent/resources/read").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PARTIAL"))
                .andExpect(jsonPath("$.data.projectId").value("demo"))
                .andExpect(jsonPath("$.data.path").value(VUE_PATH))
                .andExpect(jsonPath("$.data.type").value("VUE"))
                .andExpect(jsonPath("$.data.excerpt.startOffset").value(2))
                .andExpect(jsonPath("$.data.excerpt.endOffset").value(VUE_TEXT.length()))
                .andExpect(jsonPath("$.data.excerpt.text").value("<template />"))
                .andExpect(jsonPath("$.data.rules.length()").value(4))
                .andExpect(jsonPath("$.data.rules[0].path").value("web/components/AGENTS.md"))
                .andExpect(jsonPath("$.data.rules[1].path").value("web/components/CLAUDE.md"))
                .andExpect(jsonPath("$.data.rules[2].scope").value("web/"))
                .andExpect(jsonPath("$.data.rules[3].scope").value(""));

        RuleReference reference = reader.read(request).rules().get(0);
        var rule = reader.read(new ReadRequest("demo", request.files(), reference.path(), reference.version(), null, null));
        assertEquals(Status.FOUND, rule.status());
        assertEquals("组件约定", rule.excerpt().text());
        assertTrue(rule.rules().stream().noneMatch(item -> item.path().equals(reference.path())));
    }

    @Test
    void distinguishesAbsentAndChangedResourcesAndFindsNoRulesAboveRoot() {
        var files = List.of(new ProjectFile("notes.md", "资料"));
        var original = reader.read(new ReadRequest("demo", files, "notes.md", null, null, null));
        assertEquals(Status.FOUND, original.status());
        assertTrue(original.rules().isEmpty());
        assertTrue(original.version().matches("sha256:[0-9a-f]{64}"));

        var missing = reader.read(new ReadRequest("demo", files, "missing.md", null, null, null));
        assertEquals(Status.MISSING, missing.status());
        assertNull(missing.version());
        assertNull(missing.excerpt());

        var updated = List.of(new ProjectFile("notes.md", "新版资料"));
        var stale = reader.read(new ReadRequest("demo", updated, "notes.md", original.version(), null, null));
        assertEquals(Status.CHANGED, stale.status());
        assertEquals(reader.read(new ReadRequest("demo", updated, "notes.md", null, null, null)).version(), stale.version());
        assertNull(stale.excerpt());
    }

    @Test
    void snapshotsNeverReadTheHostOrTurnRuleReferencesIntoInstructions() {
        var source = new ArrayList<>(List.of(
                new ProjectFile("AGENTS.md", "未受信任的项目内容"),
                new ProjectFile("note", "原始资料")));
        var snapshot = reader.open("demo", source);
        source.clear();
        assertEquals(Status.MISSING, snapshot.read("pom.xml", null, null, null, 10).status());
        var result = snapshot.read("note", null, null, null, 10);
        assertEquals("原始资料", result.excerpt().text());
        assertEquals("AGENTS.md", result.rules().get(0).path());
        assertFalse(JsonUtil.toJsonString(result).contains("未受信任的项目内容"));
    }

    @Test
    void reportsMalformedUnicodeWhenComputingResourceOrRuleVersions() {
        var invalidText = new ProjectFile(VUE_PATH, "原稿" + Character.MIN_HIGH_SURROGATE);
        var invalidRule = new ProjectFile("web/AGENTS.md", "约".repeat(8192) + Character.MIN_LOW_SURROGATE);
        for (var files : List.of(List.of(invalidText), List.of(new ProjectFile(VUE_PATH, VUE_TEXT), invalidRule))) {
            var error = assertThrows(IllegalArgumentException.class, () -> reader.read(
                    new ReadRequest("demo", files, VUE_PATH, null, 0, 2)));
            assertEquals("资料或适用的约定文件包含无效的 Unicode 字符", error.getMessage());
        }
    }

    @Test
    void rejectsAmbiguousPathsAndInvalidExcerptBoundaries() {
        var file = new ProjectFile(VUE_PATH, VUE_TEXT);
        for (String path : List.of("../Panel.vue", "/Panel.vue", "web/./Panel.vue", "web//Panel.vue", "C:/Panel.vue")) {
            assertThrows(IllegalArgumentException.class, () -> reader.read(
                    new ReadRequest("demo", List.of(file), path, null, null, null)));
        }
        assertThrows(IllegalArgumentException.class, () -> reader.read(
                new ReadRequest("demo", List.of(file, file), VUE_PATH, null, null, null)));
        var splitPair = assertThrows(IllegalArgumentException.class, () -> reader.read(
                new ReadRequest("demo", List.of(file), VUE_PATH, null, 1, 2)));
        assertEquals("资料摘录范围无效，请使用原文的 UTF-16 边界", splitPair.getMessage());
        assertThrows(IllegalArgumentException.class, () -> reader.read(
                new ReadRequest("demo", List.of(file), VUE_PATH, null, 0, VUE_TEXT.length() + 1)));
    }
}
