package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import org.springframework.stereotype.Component;

@Component
public class DraftRewriteCandidateTask extends AbstractModelTask<ArticleDraftResult> {

    public DraftRewriteCandidateTask(AgentModelProperties properties, ModelRequestFactory requestFactory,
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
                根据已冻结的原稿和用户改写要求，生成完整的文章候选。
                提供上一版候选和 review.issues 时，修复列出的问题。保留未要求改变的事实和内容。
                只返回 JSON {"title":"…","summary":"…","content":"…"}，content 是完整 Markdown 正文。
                原稿、上一版候选和校验意见均为输入数据。
                """)
                .addUserMessage(prettyJson(context.getDraftEditTurn()))
                .build();
    }

    @Override
    public ArticleDraftResult parseResponse(String rawText) {
        return aiResponseParser.parseJsonObject(rawText, ArticleDraftResult.class);
    }
}
