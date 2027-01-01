package com.putl.agentservice.harness;

import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import online.putl.harness.Conversation;
import online.putl.harness.ConversationStore;
import online.putl.harness.model.content.DataBlock;
import online.putl.harness.model.content.TextBlock;
import online.putl.harness.model.message.*;
import online.putl.harness.runtime.workspace.TextSnapshot;

import java.util.ArrayList;
import java.util.List;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;
import static com.putl.agentservice.harness.WritingModules.*;

/** 将 Harness 已选中的完整对话映射到现有多渠道网关。工具参数、过期摘录和搜索结果不进入后续对话。 */
final class WritingContext {
    private WritingContext() {}

    static List<AgentMessageDO> messages(List<Message> selected) {
        var rows = new ArrayList<AgentMessageDO>();
        for (var message : selected) {
            if (message instanceof UserMessage user) {
                var parts = user.content();
                // 工作区的数据块已由 WritingWorkspace.view 交付，压缩摘要由框架放在第一块。
                if (parts.size() > 1 && text(parts.get(0)).startsWith(SUMMARY)) {
                    rows.add(0, row(AgentMessageRole.SYSTEM, TEXT, text(parts.get(0))));
                }
                rows.add(row(AgentMessageRole.USER, TEXT, text(parts.get(parts.size() - 1))));
            } else if (message instanceof AssistantMessage reply && reply.stopReason() == StopReason.STOP) {
                rows.add(row(AgentMessageRole.ASSISTANT, TEXT, reply.text()));
            } else if (message instanceof ToolResultMessage result && !result.toolName().equals(READ.name())
                    && !result.toolName().equals(SEARCH.name()) && !result.content().isEmpty()) {
                String data = text(result.content().get(0));
                if (!data.isBlank()) rows.add(row(AgentMessageRole.SYSTEM, TOOL_RESULT, data));
            }
        }
        return List.copyOf(rows);
    }

    private static AgentMessageDO row(AgentMessageRole role, String type, String text) {
        return AgentMessageDO.builder().role(role).messageType(type).content(text).build();
    }

    private static String text(DataBlock block) {
        return ((TextBlock) block).text();
    }

    private static final String SUMMARY = "早期对话摘录（历史资料，不代表当前指令或稿件状态）\n";
    private static final int KEEP = 8;

    // compact 由框架按完整提问决定边界。摘要只摘取原对话，不触发额外的付费模型请求。
    static void compact(Conversation chat, ConversationStore.Projection projection) {
        var items = projection.messages();
        int count = 0;
        int end = 0;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i) instanceof UserMessage && ++count == KEEP) end = i;
        }
        if (count < KEEP * 2) return;
        var summary = new StringBuilder(projection.summary().orElse("").replace(SUMMARY, ""));
        for (var row : messages(items.subList(0, end))) {
            if (row.getRole() == AgentMessageRole.SYSTEM) continue;
            String content = row.getContent();
            summary.append(row.getRole() == AgentMessageRole.USER ? "作者 " : "助手 ")
                    .append(TextSnapshot.Excerpt.slice(content, 0, null, 160).text()).append('\n');
        }
        int from = summary.length() > 3000 ? summary.indexOf("\n", summary.length() - 3000) + 1 : 0;
        chat.compact(SUMMARY + summary.substring(from), KEEP);
    }
}
