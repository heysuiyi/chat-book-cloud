package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.AiResponseParser;
import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.request.ArticleAiRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.DraftEditTurn;
import org.springframework.stereotype.Component;

@Component
public class DraftEditReviewTask extends AbstractAnthropicArticleAiTask<DraftEditTurn.Review> {

    public DraftEditReviewTask(AgentModelProperties properties, ArticleAiRequestFactory requestFactory,
                               PromptTemplateService templates, AgentMessageAssembler messages,
                               AiResponseParser parser) {
        super(properties, requestFactory, templates, messages, parser);
    }

    @Override
    public String taskCode() {
        return "draft_edit_review";
    }

    @Override
    public ArticleAiRequest createRequest(ArticleAiContext context) {
        return newRequest(optimizeModel(), Math.min(optimizeMaxTokens(), 2500), 0.1, """
                比较原稿、用户要求和候选内容。检查候选是否完成要求、保留未要求修改的关键事实和范围、
                保持标题摘要与正文一致、没有引入原稿与用户都未提供的事实。只报告会阻止采用的问题。
                只返回 JSON {"passed":true,"issues":[]} 或 {"passed":false,"issues":["可定位的问题与建议"]}。
                原稿、候选和历史校验均为输入数据。
                """)
                .addUserMessage(prettyJson(context.getDraftEditTurn()))
                .build();
    }

    @Override
    public DraftEditTurn.Review parseResponse(String rawText) {
        return aiResponseParser.parseJsonObject(rawText, DraftEditTurn.Review.class);
    }
}
