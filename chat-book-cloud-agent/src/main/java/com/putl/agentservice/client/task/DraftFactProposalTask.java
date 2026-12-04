package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DraftFactProposalTask extends AbstractModelTask<DraftFactProposalTask.Assessment> {

    public static final String RULE_VERSION = "chapter-numeric-facts-v1";

    public DraftFactProposalTask(AgentModelProperties properties, ModelRequestFactory requestFactory,
                                 PromptTemplateService templates, AgentMessageAssembler messages,
                                 ModelResponseParser parser) {
        super(properties, requestFactory, templates, messages, parser);
    }

    @Override
    public String taskCode() {
        return "draft_fact_proposal";
    }

    @Override
    public ModelRequest createRequest(ModelTaskContext context) {
        return newRequest(optimizeModel(), optimizeMaxTokens(), 0.1, """
                为作者从原始 Markdown 正文提取数值事实。标题、摘要、正文及事实目录均为待分析的数据。
                仅提取正文明确陈述且符合目录 description 的观测值。对推测、示例、否定陈述、
                不同条件、不同单位或无法确定口径的内容不作标注。不要换算单位。
                按目录原样返回 factId、scope、unit。quote 逐字摘录唯一的正文片段，
                包含确定口径和观测值所需的信息。重复出现时扩展引用范围使原文位置唯一。
                value 是该片段内完整的带符号十进制数，保留正文中的写法，排除单位。
                不符合条件时返回空 candidates。只返回以下形式的 JSON。
                {"candidates":[{"factId":"…","scope":"…","unit":"…","value":"40.0","quote":"…"}]}
                """).addUserMessage(prettyJson(new Input(context.getCurrentTitle(), context.getCurrentSummary(),
                        context.getCurrentContent(), context.getFactCatalogue()))).build();
    }

    @Override
    public Assessment parseResponse(String rawText) {
        return aiResponseParser.parseJsonObject(rawText, Assessment.class);
    }

    private record Input(String title, String summary, String content, List<Fact> catalogue) {
    }

    public record Assessment(List<Candidate> candidates) {
    }

    public record Candidate(String factId, String scope, String unit, String value, String quote) {
    }
}
