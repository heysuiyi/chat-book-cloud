package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.vo.ProjectReadTurn.Action;
import com.putl.agentservice.model.vo.ProjectReadTurn.Decision;
import com.putl.agentservice.model.vo.ProjectReadTurn.Selection;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.client.task.PromptText.json;

@Component
@RequiredArgsConstructor
public class ProjectReadDecisionTask implements ModelTask<ProjectReadTurn, Decision> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    @Override
    public String taskCode() {
        return "project_read_decision";
    }

    @Override
    public ModelRequest createRequest(ProjectReadTurn input) {
        // 读完还需要一轮判断。与 Harness 使用同一份剩余额度，避免最后一轮仍示范读取。
        int limit = input.decisionsLeft() <= 1 || input.paths().isEmpty() ? 0
                : Math.min(input.maxReadsThisTurn(), input.readsLeft());
        String prompt = templates.load(PromptTemplates.PROJECT_READ_DECISION);
        if (limit > 0) {
            var first = new Selection("说明.md", null, null, null);
            var example = limit == 1 ? new Decision(Action.READ, first)
                    : new Decision(Action.READ, null, List.of(first, new Selection("数据.txt", null, 0, 80)));
            prompt += "\n\n" + templates.load(PromptTemplates.PROJECT_READ_SELECTION)
                    + "\n本轮最多读取 " + limit + " 项。\n" + json(example);
        } else {
            prompt += "\n本轮只能根据已有摘录结束取证。";
        }
        prompt += "\n" + json(new Decision(Action.FINISH, null)) + "\n" + json(new Decision(Action.INSUFFICIENT, null));
        return requests.chat(0.1, prompt).schema(TaskSchemas.projectRead(limit > 0)).addUserMessage(json(input)).build();
    }

    @Override
    public Decision parseResponse(String rawText) {
        return parser.parseAction(rawText, Decision.class);
    }
}
