package com.putl.agentservice.model.dto;

import org.springframework.util.StringUtils;

public record PreciseDraftEdit(String originalText, String replacement) {

    public String applyTo(String content) {
        requireChange();
        int start = content == null ? -1 : content.indexOf(originalText);
        if (start < 0) {
            throw new IllegalArgumentException("当前草稿中找不到原文，请重新读取草稿");
        }
        if (content.indexOf(originalText, start + 1) >= 0) {
            throw new IllegalArgumentException("原文出现多次，请带上相邻文字以确定唯一位置");
        }
        String revised = content.substring(0, start) + replacement + content.substring(start + originalText.length());
        if (!StringUtils.hasText(revised)) {
            throw new IllegalArgumentException("修改后的草稿正文不能为空");
        }
        return revised;
    }

    public String replaceSelection(String selection) {
        requireChange();
        if (!originalText.equals(selection)) {
            throw new IllegalArgumentException("精确修改的原文与编辑器选区不一致");
        }
        return replacement;
    }

    private void requireChange() {
        if (!StringUtils.hasText(originalText) || replacement == null || originalText.equals(replacement)) {
            throw new IllegalArgumentException("请提供待修改的原文和改写后的内容");
        }
    }
}
