package com.putl.agentservice.client.engine.request;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

/** 工作区按字符选材，此处对已经组装好的模型请求估算 token，并为输出留足空间。 */
public record RequestBudget(int window, int reservedOutput) {
    public static RequestBudget forModel(ModelCatalogService.Model model, Integer requested) {
        int limit = requested == null ? 0 : Math.max(0, requested);
        if (model.maxOutputTokens() != null) limit = Math.min(limit, model.maxOutputTokens());
        return new RequestBudget(model.contextWindowTokens(), Math.min(limit, model.contextWindowTokens()));
    }

    public int available() {
        return window - reservedOutput;
    }

    public boolean fits(ModelRequest request) {
        return estimate(request) <= available();
    }

    /** 包含 JSON 转义、角色、提示词和历史。跨厂商近似值，实际用量以渠道回执为准。 */
    public static long estimate(ModelRequest request) {
        String json = JsonUtil.toJsonString(request);
        long tokens = 0;
        int letters = 0;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c < 128 && Character.isLetterOrDigit(c)) {
                if (letters++ % 3 == 0) tokens++;
            } else {
                letters = 0;
                tokens++;
            }
        }
        return tokens;
    }
}
