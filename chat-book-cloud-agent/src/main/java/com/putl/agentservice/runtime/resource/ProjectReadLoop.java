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
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime;
import online.putl.harness.Role;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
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
        List<String> paths = snapshot.paths();
        var run = new HarnessRun();
        var selections = new ArrayList<Selection>(MAX_DECISIONS);
        var reads = new ArrayList<ReadResult>(MAX_DECISIONS);
        Tool.Reader read = invocation -> run.invoke(() -> {
            var selection = selections.get(Integer.parseInt(invocation.call().id()));
            var item = snapshot.read(selection.path(), selection.expectedVersion(),
                    selection.startOffset(), selection.endOffset(), MAX_EXCERPT_LENGTH);
            reads.add(item);
            return observation(item);
        });
        var harness = Harness.builder().maxTurns(MAX_DECISIONS)
                .runtime((task, tools) -> List.of(new HarnessRuntime.Stage(READER, task, ProjectReadLoop::accepted)))
                .workspace(context -> {
                    context.tool(new Tool(READ, invocation -> true, read));
                    // 结构化回执带有规则引用等额外字段，仅在完整读取历史入选时送往模型。
                    context.authorizingRequests(input -> input.observations().size() == reads.size()
                            && input.observations().stream().allMatch(item -> item.status() == Observation.Status.SUCCESS));
                })
                .model(input -> run.invoke(() -> decide(new ProjectReadTurn(request.instruction(), paths,
                        List.copyOf(reads), MAX_DECISIONS - input.turn() + 1), selections)))
                .build();
        var result = run.execute(harness, "项目取证");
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

    private static boolean accepted(ModelRequest request, Decision.Finish finish) {
        return Action.FINISH.name().equals(finish.answer()) && request.observations().stream()
                .anyMatch(item -> !item.evidence().isEmpty() && StringUtils.hasText(item.text()));
    }

    public record Request(String projectId, List<ProjectFile> files, String instruction) {
    }

    public record Result(Status status, List<ReadResult> observations) {
    }

    public enum Status {
        COMPLETE, INSUFFICIENT, REPEATED_REQUEST, BUDGET_EXHAUSTED
    }
}
