package com.putl.agentservice.runtime.resource;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import com.putl.agentservice.runtime.HarnessRun;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadResult;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.Snapshot;
import online.putl.harness.ContextAssembler.Block;
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime;
import online.putl.harness.ReadHistory;
import online.putl.harness.Role;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.core.CompletionChecks;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.Tool;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class ProjectReadLoop {

    private static final int MAX_DECISIONS = 4;
    private static final int MAX_EXCERPT_LENGTH = 4_000;
    private static final Tool.Spec READ = new Tool.Spec("read_project", "读取选定的项目快照区间", Map.of());
    private static final Role READER = new Role("reader", "", Set.of(READ.name()));

    private final ProjectResourceReader reader;
    private final ModelTaskExecutor engine;
    private final ProjectReadDecisionTask decisionTask;

    public ProjectReadLoop(ProjectResourceReader reader, ModelTaskExecutor engine, ProjectReadDecisionTask decisionTask) {
        this.reader = reader;
        this.engine = engine;
        this.decisionTask = decisionTask;
    }

    public Result collect(Request request) {
        if (!StringUtils.hasText(request.instruction())) {
            throw new IllegalArgumentException("请说明需要查找的资料");
        }
        var snapshot = reader.open(request.projectId(), request.files());
        var run = new HarnessRun();
        var selections = new ArrayList<Selection>(MAX_DECISIONS);
        var reads = new ArrayList<ReadResult>(MAX_DECISIONS);
        var harness = Harness.builder().maxTurns(MAX_DECISIONS)
                .runtime((task, tools) -> List.of(new HarnessRuntime.Stage(READER, task,
                        (input, finish) -> accepted(input, finish, reads))))
                .workspace(context -> {
                    var source = context.input(Snapshot.class);
                    context.data((view, role, task) -> List.of(Block.data("question", request.instruction(), 0, true)));
                    Tool.Reader read = invocation -> run.invoke(() -> {
                        var selection = selections.get(Integer.parseInt(invocation.call().id()));
                        var item = source.read(selection.path(), selection.expectedVersion(),
                                selection.startOffset(), selection.endOffset(), MAX_EXCERPT_LENGTH);
                        reads.add(item);
                        return observation(item);
                    });
                    context.tool(new Tool(READ, invocation -> true, read));
                    // 带有规则引用的业务回执仅在同一角色仍能看到同版、同范围的读取结果时发送。
                    context.authorizingRequests(input -> visible(input, context.reads(READER), reads));
                })
                .model(input -> run.invoke(() -> {
                    String question = input.messages().stream().filter(block -> "question".equals(block.source()))
                            .findFirst().orElseThrow().text();
                    return decide(new ProjectReadTurn(question, snapshot.paths(), List.copyOf(reads),
                            MAX_DECISIONS - input.turn() + 1), selections);
                })).build();
        var result = run.execute(harness, "项目取证", snapshot);
        Status status = switch (result.status()) {
            case COMPLETED -> Status.COMPLETE;
            case REJECTED -> Status.INSUFFICIENT;
            case DUPLICATE_CALL -> Status.REPEATED_REQUEST;
            case TURN_LIMIT -> Status.BUDGET_EXHAUSTED;
            default -> throw new IllegalStateException("项目取证未正常完成：" + result.status());
        };
        return new Result(status, List.copyOf(reads));
    }

    private Decision decide(ProjectReadTurn turn, List<Selection> selections) {
        var invocation = engine.execute(decisionTask, ModelTaskContext.builder().projectReadTurn(turn).build());
        var decision = invocation == null ? null : invocation.getData();
        if (decision == null || decision.action() == null) {
            throw new IllegalStateException("模型未返回取证动作");
        }
        if (decision.action() != Action.READ) return new Decision.Finish(decision.action().name());
        Selection selection = decision.read();
        if (selection == null || !StringUtils.hasText(selection.path())) {
            throw new IllegalStateException("模型未指定读取路径");
        }
        // 首次出现的位置作为调用 ID。按完整 Selection 去重，路径再长也不会截断或产生哈希碰撞。
        selections.add(selection);
        String id = Integer.toString(selections.indexOf(selection));
        return new Decision.Use(new Tool.Call(id, READ.name(), Map.of()));
    }

    private static Observation.Output observation(ReadResult read) {
        var excerpt = read.excerpt();
        if (excerpt == null || excerpt.text().isEmpty()) return new Observation.Output("");
        var evidence = new TextEvidence(read.path(), read.version(), "text",
                excerpt.startOffset(), excerpt.endOffset(), 0);
        return new Observation.Output(excerpt.text(), List.of(evidence));
    }

    private static boolean visible(ModelRequest input, ReadHistory history, List<ReadResult> reads) {
        if (input.observations().size() != reads.size()) return false;
        for (int i = 0; i < reads.size(); i++) {
            var selected = input.observations().get(i);
            var expected = observation(reads.get(i));
            if (selected.status() != Observation.Status.SUCCESS || !selected.text().equals(expected.text())
                    || !selected.evidence().equals(expected.evidence())) return false;
            for (var span : selected.evidence()) {
                if (!history.covers(span.resource(), span.version(), span.representation(), span.start(), span.end())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean accepted(ModelRequest input, Decision.Finish finish, List<ReadResult> reads) {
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
