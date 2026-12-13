package com.putl.agentservice.client.task;

import com.putl.agentservice.model.vo.NotebookSummary;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.Objects;

final class PromptText {
    private PromptText() {}

    static String prettyJson(Object value) {
        try {
            return JsonUtil.getObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalArgumentException("无法构建模型输入", error);
        }
    }

    static String notebookJson(NotebookSummary notebook) {
        return prettyJson(notebook == null ? new NotebookSummary() : notebook);
    }

    static String text(String value) {
        return Objects.toString(value, "");
    }
}
