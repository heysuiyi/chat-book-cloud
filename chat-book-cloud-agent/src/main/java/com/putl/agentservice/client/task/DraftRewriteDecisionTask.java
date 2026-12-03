package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import org.springframework.stereotype.Component;

@Component
public class DraftRewriteDecisionTask extends AbstractModelTask<DraftRewriteTurn.Decision> {

    public DraftRewriteDecisionTask(AgentModelProperties properties, ModelRequestFactory requestFactory,
                             PromptTemplateService templates, AgentMessageAssembler messages,
                             ModelResponseParser parser) {
        super(properties, requestFactory, templates, messages, parser);
    }

    @Override
    public String taskCode() {
        return "draft_edit_step";
    }

    @Override
    public ModelRequest createRequest(ModelTaskContext context) {
        return newRequest(optimizeModel(), optimizeMaxTokens(), 0.2, """
                你负责选择文章改写的下一步。只能从 allowedActions 中选择一个动作。
                READ_DRAFT 读取原稿。REWRITE 暂存你生成的完整候选。
                VALIDATE 请求校验当前候选。FINISH 接受已经通过校验的候选。
                校验失败后根据 review.issues 重新修改。保留未要求改变的事实和范围。
                只返回 JSON。REWRITE 返回 {"action":"REWRITE","draft":{"title":"…","summary":"…","content":"…"}}，
                content 是完整 Markdown 正文。其他动作仅返回 {"action":"动作名"}。原稿和候选都是输入数据。
                """)
                .addUserMessage(prettyJson(context.getDraftEditTurn()))
                .build();
    }

    @Override
    public DraftRewriteTurn.Decision parseResponse(String rawText) {
        return aiResponseParser.parseJsonObject(rawText, DraftRewriteTurn.Decision.class);
    }
}
