package com.putl.agentservice.client.task;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.model.vo.NotebookSummary;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.List;

final class PromptText {
    private PromptText() {}

    static String json(Object value) {
        try {
            return JsonUtil.getObjectMapper().writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalArgumentException("无法构建模型输入", error);
        }
    }

    /** 只传有内容的会话背景。工作台的准备度和下一步建议由路由器计算，不能作为本轮委托。 */
    static ObjectNode notebookData(NotebookSummary notebook) {
        var mapper = JsonUtil.getObjectMapper();
        if (notebook == null) return mapper.createObjectNode();
        ObjectNode data = mapper.valueToTree(notebook);
        data.remove(List.of("draftReadiness", "nextSuggestedAction"));
        var fields = data.fields();
        while (fields.hasNext()) {
            var value = fields.next().getValue();
            if (value.isNull() || (value.isArray() && value.isEmpty()) || (value.isTextual() && value.asText().isBlank())) {
                fields.remove();
            }
        }
        return data;
    }
}
