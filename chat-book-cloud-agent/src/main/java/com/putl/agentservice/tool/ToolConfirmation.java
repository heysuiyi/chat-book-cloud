package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.workspace.WritingOutcome;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

/** 可直接呈现的操作回执。只读服务端核验过的结果，不从对话历史推断执行状态。 */
final class ToolConfirmation {
    private ToolConfirmation() {}

    static WritingOutcome executed(WritingTool tool, ApprovalArguments args, WorkspaceToolActions.Result result,
                                   String operationId) {
        JsonNode value = JsonUtil.getObjectMapper().valueToTree(result.modelResult());
        Integer article = args.article() == null ? null : args.article().articleId();
        // 没有采用新版本时只说明原因，不能通知画布以「改稿成功」刷新。
        if (tool == WritingTool.PROJECT_REVISION && !value.path("saved").asBoolean(true)) {
            throw new IllegalArgumentException(value.path("reason").asText("资料不足，稿件保持不变。"));
        }
        if (tool == WritingTool.REPAIR_FINDING && !value.hasNonNull("candidateVersionNo")) {
            throw new IllegalArgumentException("复验未通过，稿件保持不变。");
        }
        String context = switch (tool) {
            case READ_WRITING_PLAN, SAVE_WRITING_PLAN, UPDATE_WRITING_PLAN -> "写作计划 " + value;
            case REVIEW_DRAFT -> "审稿回执 reviewResultId=run-" + operationId + "，问题按展示顺序从 0 开始编号。";
            default -> null;
        };
        String summary = describe(tool.id(), value);
        if (summary == null) summary = switch (tool) {
            case READ_WRITING_PLAN -> "已打开写作计划 v" + version(value, "version") + "。";
            case READ_DRAFT -> "当前稿件 v" + version(value, "currentVersionNo") + "\n\n" + value.path("content").asText("");
            case OPEN_DRAFT_EDITOR -> "已打开当前稿件 v" + args.draftVersion() + "。";
            case REVISE_DRAFT -> "稿件已保存为 v" + version(value, "candidateVersionNo") + "。";
            case REPAIR_FINDING -> "已修复并保存为 v" + version(value, "candidateVersionNo") + "。";
            case PROJECT_REVISION -> "已根据项目资料改稿并保存为 v" + version(value.path("version"), "candidateVersionNo") + "。";
            case ANNOTATE_FACTS -> facts(value);
            case PUBLISH_DRAFT -> status(value, "PUBLISHED", "文章已发布。");
            case UNPUBLISH_ARTICLE -> status(value, "UNPUBLISHED", "文章已下架。");
            case DELETE_DRAFT -> status(value, "DELETED", "草稿已删除。");
            default -> throw new IllegalStateException("工具回执不完整，请先核对操作结果");
        };
        return new WritingOutcome(tool, summary, article, context);
    }

    private static String facts(JsonNode value) {
        var text = new StringBuilder("可采用的事实标注共 ").append(value.path("proposals").size()).append(" 项。");
        for (var item : value.path("proposals")) {
            text.append("\n\n").append(plain(item.path("factId").asText())).append("　")
                    .append(plain(item.path("quote").asText()));
        }
        return text.toString();
    }

    private static int version(JsonNode value, String field) {
        int version = value.path(field).asInt();
        if (version <= 0) throw new IllegalStateException("未取得有效版本，请先核对操作结果");
        return version;
    }

    private static String status(JsonNode value, String required, String message) {
        if (!required.equals(value.path("status").asText())) throw new IllegalStateException("请先核对文章状态");
        return message;
    }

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
