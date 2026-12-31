export const PREVIEW_PLAYBACK_INTERVAL_MS = 24;

// 连续的英文数字和空白各为一个片段，其余按 Unicode 码点逐个显示。
export function tokenizePreviewDelta(delta = '') {
    return String(delta || '').match(/[A-Za-z0-9]+|\s+|./gu) ?? [];
}

export function resolvePreviewPlaybackBudget(queueLength = 0) {
    if (queueLength > 120) {
        return { maxTokens: 12, maxChars: 36 };
    }
    if (queueLength > 60) {
        return { maxTokens: 8, maxChars: 24 };
    }
    if (queueLength > 24) {
        return { maxTokens: 4, maxChars: 16 };
    }
    return { maxTokens: 2, maxChars: 10 };
}

export function consumePreviewPlaybackTokens(queue = [], budget) {
    if (!Array.isArray(queue) || !queue.length) return '';
    const { maxTokens, maxChars } = budget ?? resolvePreviewPlaybackBudget(queue.length);
    let count = 0;
    let delta = '';
    while (count < queue.length && count < maxTokens) {
        const token = String(queue[count] ?? '');
        if (delta && delta.length + token.length > maxChars) break;
        delta += token;
        count++;
    }
    // 每帧只移动一次剩余队列。首个长单词不可拆开，预算为零时也要推进。
    if (!count) return String(queue.shift() ?? '');
    queue.splice(0, count);
    return delta;
}
