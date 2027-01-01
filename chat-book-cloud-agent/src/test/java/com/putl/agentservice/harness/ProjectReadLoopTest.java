package com.putl.agentservice.harness;

import com.putl.agentservice.api.http.ProjectResourceController;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Decision;
import com.putl.agentservice.model.vo.ProjectReadTurn.Feedback;
import com.putl.agentservice.model.vo.ProjectReadTurn.ReadResult;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import online.putl.harness.runtime.workspace.TextSnapshot.Status;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    private final ProjectReadDecisionTask task = new ProjectReadDecisionTask(
            new ModelRequestFactory(new AgentModelProperties()), new ModelResponseParser(), new PromptTemplateLoader());
    private final ProjectReadLoop loop = new ProjectReadLoop(reader, engine, task);

    @Test
    void matchesConcurrentReadsByCallAndTurnAndFollowsUpOnlyOnTheChangedSource() {
        var request = new ProjectReadLoop.Request("demo", List.of(
                new ProjectFile("long.md", "甲".repeat(3_999) + "🧪" + "乙".repeat(100_000)),
                new ProjectFile("data.csv", "版本,日期")), "比较资料");
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenAnswer(invocation -> {
            var turn = invocation.<ProjectReadTurn>getArgument(1);
            var items = turn.observations();
            var prompt = task.createRequest(turn);
            var payload = JsonUtil.parseTree(prompt.getMessages().get(0).getContent());
            return switch (turn.decisionsLeft()) {
                case 4 -> {
                    assertEquals(3, payload.path("maxReadsThisTurn").asInt());
                    assertEquals(4, turn.readsLeft());
                    assertEquals(0, items.size());
                    yield result(task.parseResponse("""
                            {"action":"READ","reads":[{"path":"long.md"},{"path":"missing.md"},
                            {"path":"data.csv","expectedVersion":"old"}]}
                            """));
                }
                case 3 -> {
                    assertEquals(1, turn.maxReadsThisTurn());
                    assertEquals(1, turn.readsLeft());
                    assertEquals(List.of(1, 1, 1), items.stream().map(Feedback::turn).toList());
                    assertEquals(3, items.stream().map(Feedback::callId).distinct().count());
                    assertEquals(List.of(Status.PARTIAL, Status.MISSING, Status.CHANGED),
                            items.stream().map(item -> item.result().status()).toList());
                    assertEquals(3_999, items.get(0).result().excerpt().endOffset());
                    assertNull(items.get(2).result().excerpt());
                    assertEquals(items.get(1).callId(), payload.at("/observations/1/callId").asText());
                    yield read("data.csv", items.get(2).result().version());
                }
                case 2 -> {
                    assertEquals(0, turn.maxReadsThisTurn());
                    assertEquals(0, turn.readsLeft());
                    assertEquals(2, items.get(3).turn());
                    assertEquals("版本,日期", items.get(3).result().excerpt().text());
                    yield result(task.parseResponse("{\"action\":\"FINISH\"}"));
                }
                default -> throw new AssertionError("应已完成取证");
            };
        });

        var collected = loop.collect(request);

        assertEquals(ProjectReadLoop.Status.COMPLETE, collected.status());
        assertEquals(List.of("long.md", "missing.md", "data.csv", "data.csv"),
                collected.observations().stream().map(ReadResult::path).toList());
        verify(engine, times(3)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void rejectsWholeBatchIfItExceedsEitherCallLimitOrReusesAnId() {
        var first = new Selection("one.md", null, null, null);
        var second = new Selection("two.md", null, null, null);
        var third = new Selection("three.md", null, null, null);
        var fourth = new Selection("four.md", null, null, null);
        var fifth = new Selection("five.md", null, null, null);
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(batch(first, second, third, fourth),
                        batch(first, second, third), batch(fourth, fifth),
                        batch(first, first), batch(first, second), batch(third, first));

        var perTurn = loop.collect(request());
        assertEquals(ProjectReadLoop.Status.BUDGET_EXHAUSTED, perTurn.status());
        assertEquals(0, perTurn.observations().size());
        var total = loop.collect(request());
        assertEquals(ProjectReadLoop.Status.BUDGET_EXHAUSTED, total.status());
        assertEquals(3, total.observations().size());
        var sameTurn = loop.collect(request());
        assertEquals(ProjectReadLoop.Status.REPEATED_REQUEST, sameTurn.status());
        assertEquals(0, sameTurn.observations().size());
        var repeated = loop.collect(request());
        assertEquals(ProjectReadLoop.Status.REPEATED_REQUEST, repeated.status());
        assertEquals(2, repeated.observations().size());
    }

    @Test
    void parsesTheOriginalSingleReadAndSingleItemList() {
        var single = task.parseResponse("{\"action\":\"READ\",\"read\":{\"path\":\"a.md\"}}");
        var list = task.parseResponse("{\"action\":\"READ\",\"reads\":[{\"path\":\"a.md\"}]}");
        assertEquals(single.read(), list.reads().get(0));
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenReturn(result(list), result(single));

        var collected = loop.collect(request());

        assertEquals(ProjectReadLoop.Status.REPEATED_REQUEST, collected.status());
        assertEquals(1, collected.observations().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"READ\",\"reads\":[{\"path\":\"a.md\"},",
            "{\"action\":\"READ\",\"read\":{\"path\":\"a.md\"}} {\"action\":\"FINISH\"}",
            "{\"action\":\"READ\",\"reads\":[],\"reads\":[{\"path\":\"b.md\"}]}",
            "{\"action\":\"READ\",\"reads\":[{\"path\":\"a.md\",\"startOffset\":1.5}]}",
            "<agent_final>{\"action\":\"FINISH\"}"
    })
    void neverDispatchesAnIncompleteOrAmbiguousModelResponse(String raw) {
        assertThrows(IllegalStateException.class, () -> task.parseResponse(raw));
    }

    @Test
    void recoversFromMissingAndChangedSourcesThroughHttp() throws Exception {
        String source = "web/Panel.vue";
        var request = new ProjectReadLoop.Request("demo", List.of(
                new ProjectFile(source, "<template />"), new ProjectFile("web/AGENTS.md", "保留布局。")), "读取组件");
        AtomicInteger calls = new AtomicInteger();
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenAnswer(invocation -> {
            var turn = invocation.<ProjectReadTurn>getArgument(1);
            int step = calls.getAndIncrement();
            assertEquals(4 - step, turn.decisionsLeft());
            assertEquals(step, turn.observations().size());
            return switch (step) {
                case 0 -> {
                    assertEquals(List.of("web/AGENTS.md", source), turn.paths());
                    yield read("web/old.vue", null);
                }
                case 1 -> {
                    assertEquals(Status.MISSING, turn.observations().get(0).result().status());
                    yield read(source, "sha256:old");
                }
                case 2 -> {
                    var changed = turn.observations().get(1).result();
                    assertEquals(Status.CHANGED, changed.status());
                    assertNull(changed.excerpt());
                    yield read(source, changed.version());
                }
                case 3 -> {
                    assertEquals("<template />", turn.observations().get(2).result().excerpt().text());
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
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(result(new Decision(Action.FINISH, null)));

        assertEquals(ProjectReadLoop.Status.INSUFFICIENT, loop.collect(request()).status());
    }

    @Test
    void requiresNonblankEvidenceAndKeepsReadHistoryLocalToTheRequest() {
        var request = new ProjectReadLoop.Request("demo", List.of(new ProjectFile("draft.md", "  内容")), "查阅");
        var finish = result(new Decision(Action.FINISH, null));
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenReturn(
                result(new Decision(Action.READ, new Selection("draft.md", null, 0, 2))),
                result(new Decision(Action.READ, new Selection("draft.md", null, 2, 4))), finish,
                result(new Decision(Action.READ, new Selection("draft.md", null, 0, 2))), finish);

        assertEquals(ProjectReadLoop.Status.COMPLETE, loop.collect(request).status());
        assertEquals(ProjectReadLoop.Status.INSUFFICIENT, loop.collect(request).status());
        verify(engine, times(5)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void repeatedActionStopsWithoutAddingAnotherRead() {
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenReturn(read("absent.md", null));

        var run = loop.collect(request());

        assertEquals(ProjectReadLoop.Status.REPEATED_REQUEST, run.status());
        assertEquals(1, run.observations().size());
        verify(engine, times(2)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void budgetsDecisionsAndKeepsAnExcerptWithinItsUnicodeBoundary() {
        String content = "x".repeat(3_999) + "🧪" + "尾段";
        var request = new ProjectReadLoop.Request("demo", List.of(new ProjectFile("long.md", content)), "查找很长的资料");
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(read("long.md", null), read("missing-1.md", null), read("missing-2.md", null),
                        read("missing-3.md", null));

        var run = loop.collect(request);

        assertEquals(ProjectReadLoop.Status.BUDGET_EXHAUSTED, run.status());
        assertEquals(4, run.observations().size());
        assertEquals(Status.PARTIAL, run.observations().get(0).status());
        assertEquals(3_999, run.observations().get(0).excerpt().endOffset());
        verify(engine, times(4)).execute(eq(task), any(ProjectReadTurn.class));
    }

    private static ProjectReadLoop.Request request() {
        return new ProjectReadLoop.Request("demo", List.of(), "查找资料");
    }

    private static AiInvocationResult<Decision> read(String path, String version) {
        return result(new Decision(Action.READ, new Selection(path, version, null, null)));
    }

    private static AiInvocationResult<Decision> batch(Selection... selections) {
        return result(new Decision(Action.READ, null, List.of(selections)));
    }

    private static AiInvocationResult<Decision> result(Decision decision) {
        return new AiInvocationResult<>(decision, 0, 0, 0, "test");
    }
}
