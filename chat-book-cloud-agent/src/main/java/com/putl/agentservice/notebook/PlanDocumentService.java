package com.putl.agentservice.notebook;

import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.mapper.PlanDocuments;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class PlanDocumentService {
    private final WritingPlanService plans;
    private final PlanDocuments documents;

    public PlanDocumentService(WritingPlanService plans, PlanDocuments documents) {
        this.plans = plans;
        this.documents = documents;
    }

    public Document current(Integer sessionId, String userId) {
        return currentInSession(sessionId, userId).document();
    }

    public SessionPlan currentInSession(Integer sessionId, String userId) {
        var session = plans.requireOwnedSession(sessionId, userId);
        return new SessionPlan(currentDocument(sessionId),
                session.getTargetDraftId() != null || session.getTargetArticleId() != null);
    }

    private Document currentDocument(Integer sessionId) {
        var document = documents.current(sessionId);
        return document == null ? new Document(0, "") : document;
    }

    public Document findVersion(Integer sessionId, String userId, Integer version) {
        plans.requireOwnedSession(sessionId, userId);
        return documents.findVersion(sessionId, version);
    }

    @Transactional
    public Document save(Integer sessionId, String userId, int expectedVersion, String markdown, String approvalId) {
        // 首稿绑定也锁定这行会话。拿到锁后再判断绑定，覆盖用户确认与落稿并发的情况。
        var session = documents.lockSession(sessionId, userId);
        if (session == null) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
        if (markdown == null || markdown.isBlank() || markdown.length() > 64000) {
            throw new IllegalArgumentException("请提供有效的 Markdown 写作计划");
        }
        String text = markdown.strip();
        String confirmationId = UUID.fromString(approvalId).toString();
        // 先在会话锁内核对回执。原执行提交后，续做即使遇到新版或首稿也应返回原结果。
        var saved = documents.findApprovedResult(sessionId, confirmationId);
        if (saved != null) {
            if (saved.baseVersion() != expectedVersion || !saved.markdown().equals(text)) {
                throw new IllegalArgumentException("该审批已绑定其他写作计划");
            }
            return new Document(saved.version(), saved.markdown());
        }
        if (session.targetDraftId() != null || session.targetArticleId() != null) {
            throw new IllegalArgumentException("当前会话已关联文章，写作计划已锁定");
        }
        var current = currentDocument(sessionId);
        if (current.version() != expectedVersion) throw new IllegalArgumentException("计划文档已经更新，请重新发起操作");
        var result = current;
        if (current.version() == 0 || !current.markdown().equals(text)) {
            int version = expectedVersion + 1;
            documents.insert(sessionId, version, text);
            result = new Document(version, text);
        }
        // 版本和审批凭据随同一事务提交，正文相同时仍记录实际返回的版本。
        documents.insertApproval(sessionId, confirmationId, expectedVersion, result.version());
        return result;
    }

    public static WritingPlan forWriting(String markdown) {
        var lines = markdown.lines().map(String::strip).filter(line -> !line.isBlank()).toList();
        if (lines.isEmpty()) return null;
        String heading = lines.get(0).replaceFirst("^#+\\s*", "");
        List<String> sections = lines.stream().skip(1).filter(line -> line.matches("^#{1,6}\\s+.+"))
                .map(line -> line.replaceFirst("^#+\\s*", "")).toList();
        return new WritingPlan(heading, "", sections.isEmpty() ? List.of(heading) : sections,
                List.of(markdown), List.of(), List.of());
    }

    public static String render(WritingPlan plan) {
        var output = new StringBuilder("# ").append(plan.goal()).append("\n");
        if (!plan.audience().isBlank()) output.append("\n读者：").append(plan.audience()).append('\n');
        append(output, "大纲", plan.outline());
        append(output, "素材", plan.materials());
        append(output, "写作要求", plan.styleRules());
        append(output, "待确认", plan.openQuestions());
        return output.toString().strip();
    }

    private static void append(StringBuilder output, String heading, List<String> items) {
        if (items.isEmpty()) return;
        output.append("\n## ").append(heading).append("\n\n");
        items.forEach(item -> output.append("- ").append(item).append('\n'));
    }

    public record Document(int version, String markdown) {
    }

    public record SessionPlan(Document document, boolean draftBound) {
    }

}
