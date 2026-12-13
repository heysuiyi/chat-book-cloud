package com.putl.agentservice.runtime.resource;

import com.putl.agentservice.api.http.ProjectResourceController;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Decision;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.Status;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectReadLoopTest {

    private final ProjectResourceReader reader = new ProjectResourceReader();
    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final ProjectReadDecisionTask task = mock(ProjectReadDecisionTask.class);
    private final ProjectReadLoop loop = new ProjectReadLoop(reader, engine, task);

    @Test
    void recoversFromMissingAndChangedSourcesThroughHttp() throws Exception {
        String source = "web/Panel.vue";
        var request = new ProjectReadLoop.Request("demo", List.of(
                new ProjectFile(source, "<template />"), new ProjectFile("web/AGENTS.md", "保留布局。")), "读取组件");
        AtomicInteger calls = new AtomicInteger();
        when(engine.execute(eq(task), any(ModelTaskContext.class))).thenAnswer(invocation -> {
            var turn = invocation.<ModelTaskContext>getArgument(1).getProjectReadTurn();
            int step = calls.getAndIncrement();
            assertEquals(4 - step, turn.decisionsLeft());
            assertEquals(step, turn.observations().size());
            return switch (step) {
                case 0 -> {
                    assertEquals(List.of("web/AGENTS.md", source), turn.paths());
                    yield read("web/old.vue", null);
                }
                case 1 -> {
                    assertEquals(Status.MISSING, turn.observations().get(0).status());
                    yield read(source, "sha256:old");
                }
                case 2 -> {
                    var changed = turn.observations().get(1);
                    assertEquals(Status.CHANGED, changed.status());
                    assertNull(changed.excerpt());
                    yield read(source, changed.version());
                }
                case 3 -> {
                    assertEquals("<template />", turn.observations().get(2).excerpt().text());
                    yield result(new Decision(Action.FINISH, null));
                }
                default -> throw new AssertionError("超过决策预算");
            };
        });

        MockMvcBuilders.standaloneSetup(new ProjectResourceController(reader, loop)).build()
                .perform(post("/agent/resources/collect").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.observations[2].path").value(source))
                .andExpect(jsonPath("$.data.observations[2].type").value("VUE"))
                .andExpect(jsonPath("$.data.observations[2].excerpt.endOffset").value(12))
                .andExpect(jsonPath("$.data.observations[2].rules[0].path").value("web/AGENTS.md"));
        assertEquals(4, calls.get());
    }

    @Test
    void finishWithoutEvidenceReportsInsufficient() {
        when(engine.execute(eq(task), any(ModelTaskContext.class)))
                .thenReturn(result(new Decision(Action.FINISH, null)));

        assertEquals(ProjectReadLoop.Status.INSUFFICIENT, loop.collect(request()).status());
    }

    @Test
    void requiresNonblankEvidenceAndKeepsReadHistoryLocalToTheRequest() {
        var request = new ProjectReadLoop.Request("demo", List.of(new ProjectFile("draft.md", "  内容")), "查阅");
        var finish = result(new Decision(Action.FINISH, null));
        when(engine.execute(eq(task), any(ModelTaskContext.class))).thenReturn(
                result(new Decision(Action.READ, new Selection("draft.md", null, 0, 2))),
                result(new Decision(Action.READ, new Selection("draft.md", null, 2, 4))), finish,
                result(new Decision(Action.READ, new Selection("draft.md", null, 0, 2))), finish);

        assertEquals(ProjectReadLoop.Status.COMPLETE, loop.collect(request).status());
        assertEquals(ProjectReadLoop.Status.INSUFFICIENT, loop.collect(request).status());
        verify(engine, times(5)).execute(eq(task), any(ModelTaskContext.class));
    }

    @Test
    void repeatedActionStopsWithoutAddingAnotherRead() {
        when(engine.execute(eq(task), any(ModelTaskContext.class))).thenReturn(read("absent.md", null));

        var run = loop.collect(request());

        assertEquals(ProjectReadLoop.Status.REPEATED_REQUEST, run.status());
        assertEquals(1, run.observations().size());
        verify(engine, times(2)).execute(eq(task), any(ModelTaskContext.class));
    }

    @Test
    void budgetsDecisionsAndKeepsAnExcerptWithinItsUnicodeBoundary() {
        String content = "x".repeat(3_999) + "🧪" + "尾段";
        var request = new ProjectReadLoop.Request("demo", List.of(new ProjectFile("long.md", content)), "查找很长的资料");
        when(engine.execute(eq(task), any(ModelTaskContext.class)))
                .thenReturn(read("long.md", null), read("missing-1.md", null), read("missing-2.md", null),
                        read("missing-3.md", null));

        var run = loop.collect(request);

        assertEquals(ProjectReadLoop.Status.BUDGET_EXHAUSTED, run.status());
        assertEquals(4, run.observations().size());
        assertEquals(Status.PARTIAL, run.observations().get(0).status());
        assertEquals(3_999, run.observations().get(0).excerpt().endOffset());
        verify(engine, times(4)).execute(eq(task), any(ModelTaskContext.class));
    }

    private static ProjectReadLoop.Request request() {
        return new ProjectReadLoop.Request("demo", List.of(), "查找资料");
    }

    private static AiInvocationResult<Decision> read(String path, String version) {
        return result(new Decision(Action.READ, new Selection(path, version, null, null)));
    }

    private static AiInvocationResult<Decision> result(Decision decision) {
        return new AiInvocationResult<>(decision, 0, 0, 0, "test");
    }
}
