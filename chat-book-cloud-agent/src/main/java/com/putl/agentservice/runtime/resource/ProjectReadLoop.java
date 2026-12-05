package com.putl.agentservice.runtime.resource;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.ProjectReadDecisionTask;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadResult;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class ProjectReadLoop {

    private static final int MAX_DECISIONS = 4;
    private static final int MAX_EXCERPT_LENGTH = 4_000;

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
        List<ReadResult> observations = new ArrayList<>();
        Set<Selection> reads = new HashSet<>();
        for (int remaining = MAX_DECISIONS; remaining > 0; remaining--) {
            var turn = new ProjectReadTurn(request.instruction(), paths, List.copyOf(observations), remaining);
            var invocation = engine.execute(decisionTask, ModelTaskContext.builder().projectReadTurn(turn).build());
            var decision = invocation == null ? null : invocation.getData();
            if (decision == null || decision.action() == null) {
                throw new IllegalStateException("模型未返回取证动作");
            }
            if (decision.action() != Action.READ) {
                // 只有真实、非空的摘录能作为结束取证的依据。相关性由评审环节判断。
                boolean hasEvidence = observations.stream()
                        .anyMatch(item -> item.excerpt() != null && StringUtils.hasText(item.excerpt().text()));
                Status status = decision.action() == Action.FINISH && hasEvidence ? Status.COMPLETE : Status.INSUFFICIENT;
                return new Result(status, List.copyOf(observations));
            }
            Selection selection = decision.read();
            if (selection == null || !StringUtils.hasText(selection.path())) {
                throw new IllegalStateException("模型未指定读取路径");
            }
            if (!reads.add(selection)) {
                return new Result(Status.REPEATED_REQUEST, List.copyOf(observations));
            }
            observations.add(snapshot.read(selection.path(), selection.expectedVersion(),
                    selection.startOffset(), selection.endOffset(), MAX_EXCERPT_LENGTH));
        }
        return new Result(Status.BUDGET_EXHAUSTED, List.copyOf(observations));
    }

    public record Request(String projectId, List<ProjectFile> files, String instruction) {
    }

    public record Result(Status status, List<ReadResult> observations) {
    }

    public enum Status {
        COMPLETE, INSUFFICIENT, REPEATED_REQUEST, BUDGET_EXHAUSTED
    }
}
