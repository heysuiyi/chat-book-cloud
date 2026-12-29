package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.harness.ProjectReadLoop.Status;
import com.putl.agentservice.harness.ProjectResourceReader.ReadRequest;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Decision;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectReadContractTest {
    private static final String PATH = "notes.md";
    private static final ProjectReadLoop.Request REQUEST = new ProjectReadLoop.Request(
            "demo", List.of(new ProjectFile(PATH, "甲乙丙丁")), "核对原文");

    private final ProjectResourceReader reader = new ProjectResourceReader();
    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final ProjectReadDecisionTask task = mock(ProjectReadDecisionTask.class);
    private final ProjectReadLoop loop = new ProjectReadLoop(reader, engine, task);

    @Test
    void detectsNonAdjacentDuplicateOnLastTurnWithoutCollapsingDifferentRangesOrVersions() {
        String version = reader.read(new ReadRequest(REQUEST.projectId(), REQUEST.files(), PATH, null, null, null))
                .version();
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(read(0, 2, null))
                .thenReturn(read(0, 4, null))
                .thenReturn(read(0, 4, version))
                .thenReturn(read(0, 2, null));

        var result = loop.collect(REQUEST);

        assertEquals(Status.REPEATED_REQUEST, result.status());
        assertEquals(List.of("甲乙", "甲乙丙丁", "甲乙丙丁"),
                result.observations().stream().map(item -> item.excerpt().text()).toList());
        verify(engine, times(4)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void keepsLongPathsWithTheSameHashDistinctAndStopsOnAnExactRepeat() {
        String prefix = "sub/".repeat(70);
        String first = prefix + "Aa.md";
        String second = prefix + "BB.md";
        assertEquals(first.hashCode(), second.hashCode());
        var request = new ProjectReadLoop.Request("demo", List.of(
                new ProjectFile(first, "甲"), new ProjectFile(second, "乙")), "核对原文");
        var one = result(new Decision(Action.READ, new Selection(first, null, null, null)));
        var two = result(new Decision(Action.READ, new Selection(second, null, null, null)));
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenReturn(one).thenReturn(two).thenReturn(one);

        var collected = loop.collect(request);

        assertEquals(Status.REPEATED_REQUEST, collected.status());
        assertEquals(List.of("甲", "乙"), collected.observations().stream().map(item -> item.excerpt().text()).toList());
        verify(engine, times(3)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void lastToolFailureTakesPrecedenceOverTheTurnLimit() {
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(read(0, 1, null)).thenReturn(read(1, 2, null))
                .thenReturn(read(2, 3, null)).thenReturn(read(3, 2, null));

        assertThrows(IllegalArgumentException.class, () -> loop.collect(REQUEST));
        verify(engine, times(4)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void requiresNonBlankEvidenceAndAnExplicitFinishWithinTheSameCollection() {
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(read(0, 2, null)).thenReturn(result(new Decision(Action.FINISH, null)))
                .thenReturn(read(0, 2, null)).thenReturn(result(new Decision(Action.INSUFFICIENT, null)))
                .thenReturn(read(0, 2, null)).thenReturn(result(new Decision(Action.FINISH, null)));

        assertEquals(Status.COMPLETE, loop.collect(REQUEST).status());
        var insufficient = loop.collect(REQUEST);
        assertEquals(Status.INSUFFICIENT, insufficient.status());
        assertEquals("甲乙", insufficient.observations().get(0).excerpt().text());
        var blank = loop.collect(new ProjectReadLoop.Request("other", List.of(new ProjectFile(PATH, "  ")), "核对原文"));
        assertEquals(Status.INSUFFICIENT, blank.status());
        assertEquals(1, blank.observations().size());
        assertEquals("  ", blank.observations().get(0).excerpt().text());
    }

    @Test
    void propagatesDispatchFailureAfterReadingWithoutRetryingOrReportingPartialSuccess() {
        var failure = new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_TIMEOUT);
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(read(0, 2, null)).thenThrow(failure);

        assertSame(failure, assertThrows(ModelDispatchException.class, () -> loop.collect(REQUEST)));
        verify(engine, times(2)).execute(eq(task), any(ProjectReadTurn.class));
    }

    @ParameterizedTest
    @MethodSource("invalidDecisions")
    void preservesModelContractFailures(AiInvocationResult<Decision> reply, String expectedMessage) {
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenReturn(reply);

        assertEquals(expectedMessage, assertThrows(IllegalStateException.class, () -> loop.collect(REQUEST)).getMessage());
        verify(engine).execute(eq(task), any(ProjectReadTurn.class));
    }

    private static Stream<Arguments> invalidDecisions() {
        var source = new Selection(PATH, null, null, null);
        return Stream.of(
                Arguments.of(null, "模型未返回取证动作"),
                Arguments.of(result(null), "模型未返回取证动作"),
                Arguments.of(result(new Decision(null, null)), "模型未返回取证动作"),
                Arguments.of(result(new Decision(Action.READ, null)), "模型未指定读取路径"),
                Arguments.of(result(new Decision(Action.READ, null, List.of())), "请指定唯一的非空读取列表"),
                Arguments.of(result(new Decision(Action.READ, source, List.of(source))), "请指定唯一的非空读取列表"),
                Arguments.of(result(new Decision(Action.FINISH, null, List.of(source))), "结束取证时不能同时请求读取"),
                Arguments.of(result(new Decision(Action.READ, null, List.of(source, new Selection("", null, null, null)))),
                        "模型未指定读取路径"),
                Arguments.of(result(new Decision(Action.READ, new Selection(" ", null, null, null))), "模型未指定读取路径"));
    }

    @Test
    void failsTheCollectionIfAnIndependentReadHasAnInvalidRange() {
        var valid = new Selection(PATH, null, 0, 1);
        var invalid = new Selection(PATH, null, 2, 1);
        when(engine.execute(eq(task), any(ProjectReadTurn.class)))
                .thenReturn(result(new Decision(Action.READ, null, List.of(valid, invalid))));

        assertThrows(IllegalArgumentException.class, () -> loop.collect(REQUEST));
        verify(engine).execute(eq(task), any(ProjectReadTurn.class));
    }

    @Test
    void preservesReaderValidationErrorsWithoutAskingForAnotherDecision() {
        when(engine.execute(eq(task), any(ProjectReadTurn.class))).thenReturn(read(3, 1, null));

        assertThrows(IllegalArgumentException.class, () -> loop.collect(REQUEST));
        verify(engine).execute(eq(task), any(ProjectReadTurn.class));
    }

    private static AiInvocationResult<Decision> read(int start, int end, String version) {
        return result(new Decision(Action.READ, new Selection(PATH, version, start, end)));
    }

    private static AiInvocationResult<Decision> result(Decision decision) {
        return new AiInvocationResult<>(decision, 0, 0, 0, "test");
    }
}
