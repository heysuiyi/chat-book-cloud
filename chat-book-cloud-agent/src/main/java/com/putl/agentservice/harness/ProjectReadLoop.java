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
import online.putl.harness.AgentPlan.Stage;
import online.putl.harness.ContextAssembler;
import online.putl.harness.Harness;
import online.putl.harness.ReadHistory;
import online.putl.harness.Role;
import online.putl.harness.Workspace;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.client.Decision;
import online.putl.harness.client.DecisionSource;
import online.putl.harness.client.TurnBudget;
import online.putl.harness.client.TurnRequest;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.ExecutionMode;
import online.putl.harness.runtime.tool.Tool;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class ProjectReadLoop {

    private static final int MAX_EXCERPT_LENGTH = 4_000;
    private static final Tool.Spec READ = new Tool.Spec("read_project", "读取选定的项目快照区间", Map.of());
    private static final Role READER = new Role("reader", "", Set.of(READ.name()));

    private final ProjectResourceReader reader;
    private final ModelTaskExecutor engine;
    private final ProjectReadDecisionTask decisionTask;

    public Result collect(Request request) {
        if (!StringUtils.hasText(request.instruction())) throw new IllegalArgumentException("请说明需要查找的资料");
        var snapshot = reader.open(request.projectId(), request.files());
        return new Investigation(snapshot, snapshot.paths()).collect(request.instruction());
    }

    /** 选区、读取历史和出处只在本次项目快照内有效。 */
    @RequiredArgsConstructor
    private final class Investigation implements Workspace, DecisionSource {
        private final Snapshot snapshot;
        private final List<String> paths;

        // 工作线程只写各自的结果，向模型和调用方交付时都按 Harness 的观察顺序取回。
        private final Map<String, ReadResult> reads = new ConcurrentHashMap<>();
        private final Map<Selection, String> callIds = new HashMap<>();

        Result collect(String instruction) {
            var harness = Harness.builder().maxTurns(4).maxToolCalls(4).maxCallsPerTurn(3).maxConcurrency(2)
                    .stopOnToolFailure().workspace(this).decisions(this)
                    .plan((task, tools) -> List.of(new Stage(READER, task, ProjectReadLoop::accepted)))
                    .build();
            var result = HarnessRun.checked(harness.run(instruction));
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
            context.tool(Tool.bound(READ, Selection.class, selection -> StringUtils.hasText(selection.path()),
                    (invocation, selection) -> READER.equals(invocation.role()),
                    (invocation, selection, progress) -> {
                        var item = snapshot.read(selection.path(), selection.expectedVersion(),
                                selection.startOffset(), selection.endOffset(), MAX_EXCERPT_LENGTH);
                        reads.put(invocation.call().id(), item);
                        return Tool.Result.next(observation(item));
                    }), ExecutionMode.PARALLEL);
            // 只能把本角色已读、且仍完整入选本轮上下文的资料交给模型。
            context.authorizingRequests(input -> input.observations().size() == reads.size()
                    && input.observations().stream().allMatch(item -> visible(item, context.reads(READER))));
        }

        private boolean visible(Observation item, ReadHistory history) {
            var expected = observation(resultFor(item));
            return item.text().equals(expected.text()) && item.evidence().equals(expected.evidence())
                    && item.evidence().stream().allMatch(span -> history.covers(
                            span.resource(), span.version(), span.representation(), span.start(), span.end()));
        }

        private ReadResult resultFor(Observation item) {
            var result = reads.get(item.call().id());
            if (result == null || item.status() != Observation.Status.SUCCESS) throw new IllegalStateException("缺少项目读取回执");
            return result;
        }

        @Override
        public Decision decide(TurnRequest input) {
            throw new IllegalStateException("项目取证需要 Harness 提供本轮预算");
        }

        @Override
        public Decision decide(TurnRequest input, TurnBudget budget) {
            String instruction = input.messages().stream().filter(block -> block.kind() == ContextAssembler.Kind.TASK)
                    .findFirst().orElseThrow().text();
            var feedback = input.observations().stream()
                    .map(item -> new Feedback(item.turn(), item.call().id(), resultFor(item))).toList();
            var turn = new ProjectReadTurn(instruction, paths, feedback, budget.remainingTurns(),
                    budget.remainingToolCalls(), budget.maxCallsThisTurn());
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

    private static boolean accepted(TurnRequest input, Decision.Finish finish) {
        return Action.FINISH.name().equals(finish.answer()) && input.observations().stream()
                .anyMatch(item -> !item.evidence().isEmpty() && StringUtils.hasText(item.text()));
    }

    public record Request(String projectId, List<ProjectFile> files, String instruction) {}

    public record Result(Status status, List<ReadResult> observations) {}

    public enum Status {
        COMPLETE, INSUFFICIENT, REPEATED_REQUEST, BUDGET_EXHAUSTED
    }
}
