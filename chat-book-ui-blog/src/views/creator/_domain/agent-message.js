import {
    AGENT_MESSAGE_TYPE,
    normalizeAgentMessageType,
    normalizeMessagePayload,
    parseAgentPayload
} from '@/views/creator/_domain/agent-interaction.js';

export const AGENT_MESSAGE_MAX_LENGTH = 2000;

export function normalizeMessageRole(role) {
    const roleMap = {
        USER: 'user',
        ASSISTANT: 'assistant',
        SYSTEM: 'system'
    };
    return roleMap[role] || 'assistant';
}

export function normalizeMessage(message = {}) {
    const rawPayload = parseAgentPayload(message.payload);
    return {
        id: message.id ?? `${Date.now()}-${Math.random()}`,
        serverId: message.serverId ?? (typeof message.id === 'number' ? message.id : null),
        role: normalizeMessageRole(message.role),
        messageType: normalizeAgentMessageType(message.messageType),
        content: message.content ?? '',
        payload: normalizeMessagePayload(message.messageType, message.payload),
        activity: rawPayload?.activity ?? null,
        contextUsage: normalizeContextUsage(rawPayload?.contextUsage),
        createTime: message.createTime ?? '',
        streaming: Boolean(message.streaming)
    };
}

export function normalizeContextUsage(value) {
    if (!Number.isSafeInteger(value?.inputTokens) || value.inputTokens <= 0) return null;
    return {
        inputTokens: value.inputTokens,
        windowTokens: Number.isSafeInteger(value.windowTokens) && value.windowTokens > 0 ? value.windowTokens : null,
        model: typeof value.model === 'string' ? value.model : ''
    };
}

export function resolveCompletedStreamingMessage(current = {}, completionPayload = {}, previewText = '') {
    const resolvedPreviewText = typeof completionPayload?.previewText === 'string'
        ? completionPayload.previewText
        : String(previewText || '');
    const stableMessageId = current?.id ?? completionPayload?.finalMessage?.id;

    if (completionPayload?.finalMessage && typeof completionPayload.finalMessage === 'object') {
        const normalized = normalizeMessage({
            ...completionPayload.finalMessage,
            serverId: completionPayload.finalMessage.id,
            id: stableMessageId,
            role: completionPayload.finalMessage.role ?? 'ASSISTANT'
        });
        const shouldUsePreviewFallback = normalized.messageType === AGENT_MESSAGE_TYPE.TEXT
            && (!normalized.content || (!completionPayload.resumed && completionPayload.telemetry?.previewFallbackApplied));
        if (shouldUsePreviewFallback && resolvedPreviewText) {
            return {
                ...normalized,
                content: resolvedPreviewText
            };
        }
        return normalized;
    }

    return normalizeMessage({
        id: stableMessageId,
        serverId: completionPayload?.assistantMessageId,
        role: 'ASSISTANT',
        messageType: AGENT_MESSAGE_TYPE.TEXT,
        content: resolvedPreviewText || current.content
    });
}

export function mergeMessageActivity(current, incoming) {
    return incoming && (!current || incoming.revision >= current.revision) ? incoming : current;
}

export function applyActivityChange(activity, change) {
    if (!change?.item?.id || !Number.isInteger(change.revision)
        || change.revision <= (activity?.revision ?? 0)) return activity;
    const items = [...(activity?.items ?? [])];
    const index = items.findIndex(item => item.id === change.item.id);
    const item = typeof change.delta === 'string'
        ? { ...change.item, detail: (items[index]?.detail ?? '') + change.delta }
        : change.item;
    if (index < 0) items.push(item);
    else items[index] = item;
    return { ...activity, revision: change.revision, items };
}
