package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

/** 可直接呈现的操作回执。只读服务端核验过的结果，不从对话历史推断执行状态。 */
final class ToolConfirmation {
    private ToolConfirmation() {}

    static String describe(String tool, JsonNode result) {
        if (result == null || !result.isObject()) return null;
        if (WritingTool.writesPlan(tool) && result.path("version").asInt() > 0) {
            return "已保存写作计划 v" + result.path("version").asInt() + "。可在大纲中查看或继续调整。";
        }
        if (WritingTool.PRECISE_EDIT_DRAFT.matches(tool) && result.path("candidateVersionNo").asInt() > 0) {
            return "已替换指定原文，稿件已保存为 v" + result.path("candidateVersionNo").asInt() + "。";
        }
        if (WritingTool.PUBLISH_DRAFT.matches(tool) && "PENDING_REVIEW".equals(result.path("status").asText())) {
            return "稿件已提交审核，当前为待审核状态。审核通过后才会公开。";
        }
        if (WritingTool.REVIEW_DRAFT.matches(tool)) {
            return review(JsonUtil.getObjectMapper().convertValue(result, DraftReviewReport.class));
        }
        return null;
    }

    private static String review(DraftReviewReport report) {
        if (report.baseVersionNo() == null || report.findings() == null) {
            throw new IllegalArgumentException("审稿回执不完整，请重新发起审稿");
        }
        String heading = "已完成稿件 v" + report.baseVersionNo() + " 的依据审查。";
        if (report.findings().isEmpty()) {
            return heading + "本次没有列出待核对的陈述，仍需自行核实文中的事实与计算。";
        }
        StringBuilder summary = new StringBuilder(heading);
        int index = 0;
        for (var item : report.findings()) {
            String status = switch (item.status()) {
                case SUPPORTED -> "有依据";
                case INSUFFICIENT -> "依据不足";
                case MISSING -> "缺少依据";
            };
            summary.append("\n\n").append(++index).append(". **").append(status).append("**　")
                    .append(plain(item.claim())).append("\n\n   ").append(plain(item.explanation()));
            if (item.evidence() == null) continue;
            for (var source : item.evidence()) {
                summary.append("\n\n   参考 ").append(plain(source.sourceId())).append(" ")
                        .append(plain(source.locator())).append("「").append(plain(source.quote())).append("」");
            }
        }
        return summary.toString();
    }

    private static String plain(String text) {
        if (text == null) return "";
        return text.replaceAll("\\s+", " ").replaceAll("([\\\\`*_{}\\[\\]()<>#!|~])", "\\\\$1");
    }
}
