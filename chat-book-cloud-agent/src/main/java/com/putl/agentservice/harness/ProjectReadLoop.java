package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.harness.ProjectResourceReader.Snapshot;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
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
import online.putl.harness.runtime.tool.Tool;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class ProjectReadLoop {

    private static final int MAX_DECISIONS = 4;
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
        private final HarnessRun run = new HarnessRun();
        private final List<ReadResult> reads = new ArrayList<>(MAX_DECISIONS);
        private final List<Selection> selections = new ArrayList<>(MAX_DECISIONS);

        Investigation(String question) {
            this.question = question;
        }

        Result collect(Snapshot snapshot) {
            var harness = Harness.builder().maxTurns(MAX_DECISIONS).workspace(this)
                    .runtime((task, tools) -> List.of(new HarnessRuntime.Stage(READER, task,
                            (input, finish) -> accepted(input, finish, reads))))
                    .model(input -> run.invoke(() -> decide(input, snapshot.paths())))
                    .build();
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

        @Override
        public void prepare(WorkspaceContext context) {
            var snapshot = context.input(Snapshot.class);
            context.data((view, role, task) -> List.of(Block.data("question", question, 0, true)));
            Tool.Reader read = invocation -> run.invoke(() -> read(snapshot, invocation.call().id()));
            context.tool(new Tool(READ, invocation -> true, read));
            context.authorizingRequests(input -> visible(input, context.reads(READER), reads));
        }

        private Observation.Output read(Snapshot snapshot, String id) {
            var selection = selections.get(Integer.parseInt(id));
            var item = snapshot.read(selection.path(), selection.expectedVersion(),
                    selection.startOffset(), selection.endOffset(), MAX_EXCERPT_LENGTH);
            reads.add(item);
            return observation(item);
        }

        private Decision decide(ModelRequest input, List<String> paths) {
            String instruction = input.messages().stream().filter(block -> "question".equals(block.source()))
                    .findFirst().orElseThrow().text();
            var turn = new ProjectReadTurn(instruction, paths, List.copyOf(reads), MAX_DECISIONS - input.turn() + 1);
            var invocation = engine.execute(decisionTask, turn);
            var decision = invocation == null ? null : invocation.getData();
            if (decision == null || decision.action() == null) throw new IllegalStateException("模型未返回取证动作");
            if (decision.action() != Action.READ) return new Decision.Finish(decision.action().name());
            return select(decision.read());
        }

        private Decision select(Selection selection) {
            if (selection == null || !StringUtils.hasText(selection.path())) throw new IllegalStateException("模型未指定读取路径");
            // 完整选区决定调用标识。长路径不受 Harness 的 256 字符标识上限影响。
            if (!selections.contains(selection)) selections.add(selection);
            String id = Integer.toString(selections.indexOf(selection));
            return new Decision.Use(new Tool.Call(id, READ.name(), Map.of()));
        }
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
