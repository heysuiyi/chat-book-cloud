package com.putl.agentservice.notebook;

import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.mapper.PlanDocuments;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class PlanDocumentService {
    private final WritingPlanService plans;
    private final PlanDocuments documents;

    public PlanDocumentService(WritingPlanService plans, PlanDocuments documents) {
        this.plans = plans;
        this.documents = documents;
    }

    public Document current(Integer sessionId, String userId) {
        plans.requireOwnedSession(sessionId, userId);
        var document = documents.current(sessionId);
        return document == null ? new Document(0, "") : document;
    }

    public Document findVersion(Integer sessionId, String userId, Integer version) {
        plans.requireOwnedSession(sessionId, userId);
        return documents.findVersion(sessionId, version);
    }

    @Transactional
    public Document save(Integer sessionId, String userId, int expectedVersion, String markdown) {
        if (documents.lockSession(sessionId, userId) == null) throw new IllegalArgumentException("会话不存在或无权限访问");
        var current = current(sessionId, userId);
        if (current.version() != expectedVersion) throw new IllegalArgumentException("计划文档已经更新，请重新发起操作");
        if (markdown == null || markdown.isBlank() || markdown.length() > 64000) {
            throw new IllegalArgumentException("请提供有效的 Markdown 写作计划");
        }
        String text = markdown.strip();
        if (current.version() > 0 && current.markdown().equals(text)) return current;
        int version = expectedVersion + 1;
        documents.insert(sessionId, version, text);
        return new Document(version, text);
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

}
