package com.putl.agentservice.api.http;

import com.putl.agentservice.tool.ToolExecutor;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolApprovalControllerTest {

    @Test
    void decisionReturnsPlanPreviewAndEditorLinkWithoutInternalReceiptData() {
        ToolExecutor tools = mock(ToolExecutor.class);
        when(tools.decide(any(), any(), any(), anyBoolean(), anyBoolean(), any())).thenReturn(JsonUtil.parseTree("""
                {
                  "modelResult": {"version": 3, "markdown": "# 写作计划", "internal": "仅模型使用"},
                  "editorDraft": {"articleId": 42, "userId": 7, "content": "草稿正文"},
                  "internal": "执行记录"
                }
                """));
        var controller = new ToolApprovalController(tools);

        var response = controller.decide(new ToolApprovalController.Decision(12, "test", true, false, null));
        var json = JsonUtil.getObjectMapper().valueToTree(response.getData());
        assertEquals(3, json.path("modelResult").path("version").asInt());
        assertEquals("# 写作计划", json.path("modelResult").path("markdown").asText());
        assertEquals(42, json.path("editorDraft").path("articleId").asInt());
        assertFalse(json.has("internal"));
        assertFalse(json.path("modelResult").has("internal"));
        assertFalse(json.path("editorDraft").has("userId"));
        assertFalse(json.path("editorDraft").has("content"));
    }
}
