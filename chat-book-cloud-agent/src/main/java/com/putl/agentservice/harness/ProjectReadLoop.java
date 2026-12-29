package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.harness.ProjectResourceReader.Snapshot;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Feedback;
import com.putl.agentservice.model.vo.ProjectReadTurn.ReadResult;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import lombok.RequiredArgsConstructor;
import online.putl.harness.ContextAssembler.Block;
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime;
import online.putl.harness.ReadHistory;
import online.putl.harness.Role;
import online.putl.harness.Workspace;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.core.CompletionChecks;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.ExecutionMode;
import online.putl.harness.runtime.tool.Tool;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class ProjectReadLoop {

    private static final int MAX_DECISIONS = 4;
    private static final int MAX_READS = 4;
    private static final int MAX_READS_PER_TURN = 3;
    private static final int MAX_EXCERPT_LENGTH = 4_000;
    private static final Tool.Spec READ = new Tool.Spec("read_project", "读取选定的项目快照区间", Map.of());
    private static final Role READER = new Role("reader", "", Set.of(READ.name()));

    private final ProjectResourceReader reader;
    private final ModelTaskExecutor engine;
    private final ProjectReadDecisionTask decisionTask;

    public Result collect(Request request) {
        if (!StringUtils.hasText(request.instruction())) throw new IllegalArgumentException("请说明需要查找的资料");
        var snapshot = reader.open(request.projectId(), request.files());
        return new Investigation(request.instruction()).collect(snapshot);
    }

    /** 选区、读取历史和出处只在本次项目快照内有效。 */
    private final class Investigation implements Workspace {
        private final String question;
        // 工作线程只写各自的结果，向模型和调用方交付时都按 Harness 的观察顺序取回。
        private final Map<String, ReadResult> reads = new ConcurrentHashMap<>();
        private final Map<Selection, String> callIds = new HashMap<>();

        Investigation(String question) {
            this.question = question;
        }

        Result collect(Snapshot snapshot) {
            var paths = snapshot.paths();
            var harness = Harness.builder().maxTurns(MAX_DECISIONS)
                    .maxCallsPerTurn(MAX_READS_PER_TURN).maxToolCalls(MAX_READS).maxConcurrency(2)
                    .stopOnToolFailure().workspace(this)
                    .runtime((task, tools) -> List.of(new HarnessRuntime.Stage(READER, task,
                            (input, finish) -> accepted(input, finish, reads.values()))))
                    .model(input -> decide(input, paths))
                    .build();
            var result = HarnessRun.execute(harness, "项目取证", snapshot);
            Status status = switch (result.status()) {
                case COMPLETED -> Status.COMPLETE;
                case REJECTED -> Status.INSUFFICIENT;
                case DUPLICATE_CALL -> Status.REPEATED_REQUEST;
                case TURN_LIMIT, TOOL_LIMIT -> Status.BUDGET_EXHAUSTED;
                default -> throw new IllegalStateException("项目取证未正常完成：" + result.status());
            };
            return new Result(status, result.observations().stream().map(this::resultFor).toList());
        }

        @Override
        public void prepare(WorkspaceContext context) {
            var snapshot = context.input(Snapshot.class);
            context.data((view, role, task) -> List.of(Block.data("question", question, 0, true)));
            context.tool(Tool.bound(READ, Selection.class, selection -> StringUtils.hasText(selection.path()),
                    (invocation, selection) -> READER.equals(invocation.role()),
                    (invocation, selection, progress) -> {
                        var item = snapshot.read(selection.path(), selection.expectedVersion(),
                                selection.startOffset(), selection.endOffset(), MAX_EXCERPT_LENGTH);
                        reads.put(invocation.call().id(), item);
                        return Tool.Result.next(observation(item));
                    }), ExecutionMode.PARALLEL);
            context.authorizingRequests(input -> visible(input, context.reads(READER), reads));
        }

        private ReadResult resultFor(Observation item) {
            var result = reads.get(item.call().id());
            if (result == null) throw new IllegalStateException("缺少项目读取回执");
            return result;
        }

        private Decision decide(ModelRequest input, List<String> paths) {
            String instruction = input.messages().stream().filter(block -> "question".equals(block.source()))
                    .findFirst().orElseThrow().text();
            var feedback = input.observations().stream()
                    .map(item -> new Feedback(item.turn(), item.call().id(), resultFor(item))).toList();
            int readsLeft = MAX_READS - feedback.size();
            var turn = new ProjectReadTurn(instruction, paths, feedback, MAX_DECISIONS - input.turn() + 1,
                    readsLeft, Math.min(readsLeft, MAX_READS_PER_TURN));
            var invocation = engine.execute(decisionTask, turn);
            var decision = invocation == null ? null : invocation.getData();
            if (decision == null || decision.action() == null) throw new IllegalStateException("模型未返回取证动作");
            if (decision.action() != Action.READ) {
                if (decision.read() != null || decision.reads() != null) {
                    throw new IllegalStateException("结束取证时不能同时请求读取");
                }
                return new Decision.Finish(decision.action().name());
            }
            if (decision.reads() == null) return select(decision.read());
            if (decision.read() != null || decision.reads().isEmpty()) {
                throw new IllegalStateException("请指定唯一的非空读取列表");
            }
            var calls = decision.reads().stream().map(this::select).toList();
            return calls.size() == 1 ? calls.get(0) : new Decision.Batch(calls);
        }

        private Decision.Use select(Selection selection) {
            if (selection == null || !StringUtils.hasText(selection.path())) throw new IllegalStateException("模型未指定读取路径");
            // 相同选区即使隔轮重读也必须命中同一个调用 ID。路径和范围仅交给本次处理器。
            String id = callIds.computeIfAbsent(selection, key -> "read-" + callIds.size());
            return new Decision.Use(new Tool.Call(id, READ.name(), Map.of())).withInput(selection);
        }
    }

    private static Observation.Output observation(ReadResult read) {
        var excerpt = read.excerpt();
        if (excerpt == null || excerpt.text().isEmpty()) return new Observation.Output("");
        var evidence = new TextEvidence(read.path(), read.version(), "text",
                excerpt.startOffset(), excerpt.endOffset(), 0);
        return new Observation.Output(excerpt.text(), List.of(evidence));
    }

    private static boolean visible(ModelRequest input, ReadHistory history, Map<String, ReadResult> reads) {
        if (input.observations().size() != reads.size()) return false;
        for (var selected : input.observations()) {
            var read = reads.get(selected.call().id());
            if (read == null || !READ.name().equals(selected.call().name())
                    || selected.status() != Observation.Status.SUCCESS) return false;
            var expected = observation(read);
            if (!selected.text().equals(expected.text())
                    || !selected.evidence().equals(expected.evidence())) return false;
            for (var span : selected.evidence()) {
                if (!history.covers(span.resource(), span.version(), span.representation(), span.start(), span.end())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean accepted(ModelRequest input, Decision.Finish finish, Collection<ReadResult> reads) {
        if (!Action.FINISH.name().equals(finish.answer())) return false;
        return reads.stream().anyMatch(item -> {
            var part = item.excerpt();
            return part != null && StringUtils.hasText(part.text())
                    && CompletionChecks.shows(READ.name(), item.path(), item.version(), "text",
                            part.startOffset(), part.endOffset()).test(input, finish);
        });
    }

    public record Request(String projectId, List<ProjectFile> files, String instruction) {
    }

    public record Result(Status status, List<ReadResult> observations) {
    }

    public enum Status {
        COMPLETE, INSUFFICIENT, REPEATED_REQUEST, BUDGET_EXHAUSTED
    }
}
