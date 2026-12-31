package com.putl.agentservice.client.engine.request;

import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Component
public class AgentMessageAssembler {

    public List<ModelRequest.Message> toArticleMessages(List<AgentMessageDO> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        return messages.stream()
                .filter(Objects::nonNull)
                .filter(message -> StringUtils.hasText(message.getContent()))
                .map(message -> newArticleMessage(toArticleRole(message.getRole()), normalizeMessageContent(message)))
                .collect(Collectors.toList());
    }

    /**
     * 将消息列表转换为可读会话记录格式
     *
     * @param messages 消息列表
     * @return 格式化的会话记录字符串
     */
    public String toTranscript(List<AgentMessageDO> messages) {
        if (messages == null || messages.isEmpty()) {
            return "(暂无会话记录)";
        }
        return messages.stream()
                .filter(Objects::nonNull)
                .filter(message -> StringUtils.hasText(message.getContent()))
                .map(message -> resolveRoleName(message.getRole()) + ": " + message.getContent())
                .collect(Collectors.joining("\n\n"));
    }

    private ModelRequest.Role toArticleRole(AgentMessageRole role) {
        if (role == AgentMessageRole.ASSISTANT) {
            return ModelRequest.Role.ASSISTANT;
        }
        return ModelRequest.Role.USER;
    }

    private ModelRequest.Message newArticleMessage(ModelRequest.Role role, String content) {
        return ModelRequest.Message.of(role, content);
    }

    /**
     * 标准化消息内容
     *
     * @param message 消息对象
     * @return 标准化后的内容字符串
     */
    private String normalizeMessageContent(AgentMessageDO message) {
        if (AgentMessageTypeConstants.EDITOR_SUGGESTION.equals(message.getMessageType())) {
            String candidate = JsonUtil.parseObject(message.getPayload(), String.class);
            if (StringUtils.hasText(candidate)) {
                return defaultText(message.getContent()) + "\n\n[编辑器生成的候选正文，是否采用以保存稿件为准]\n" + candidate;
            }
        }
        if (AgentMessageTypeConstants.TOOL_RESULT.equals(message.getMessageType()) || hasOperationReceipt(message)) {
            return "[TOOL_RESULT 数据]\n" + defaultText(message.getContent());
        }
        if (message.getRole() == AgentMessageRole.SYSTEM) {
            return "[SYSTEM]\n" + defaultText(message.getContent());
        }
        return defaultText(message.getContent());
    }

    // 直接执行后，服务端已经将回执保存为可见回答。后续提问复用它，不再重复插入整篇正文。
    private boolean hasOperationReceipt(AgentMessageDO message) {
        if (message.getRole() != AgentMessageRole.ASSISTANT || !AgentMessageTypeConstants.TEXT.equals(message.getMessageType())
                || !StringUtils.hasText(message.getPayload())) return false;
        var data = JsonUtil.parseTree(message.getPayload());
        return data != null && data.path("operation").path("tool").isTextual();
    }

    /**
     * 解析角色名称
     *
     * @param role 消息角色
     * @return 角色名称字符串
     */
    private String resolveRoleName(AgentMessageRole role) {
        return role == null ? AgentMessageRole.USER.name() : role.name();
    }

    /**
     * 安全获取字符串值
     *
     * @param value 原始值
     * @return 字符串值，null 时返回空字符串
     */
    private String defaultText(String value) {
        return Objects.toString(value, "");
    }
}
