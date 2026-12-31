import { hasMeaningfulContent } from './articleContent.js';

const DRAFT_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const draftKey = (userId, articleId) => `draft:${userId}:${articleId ?? 'new'}`;

function hasContent(draft) {
    return draft && hasMeaningfulContent(draft.articleId, draft.title, draft.content, draft.abstractText);
}

export function saveDraft(userId, articleId, data) {
    if (!userId || !data) return false;

    const draft = {
        articleId: articleId ?? null,
        currentVersionNo: data.currentVersionNo ?? null,
        updatedAt: data.updatedAt ?? null,
        title: data.title ?? '',
        content: data.content ?? '',
        contentFormat: data.contentFormat ?? 'HTML',
        articleType: data.articleType,
        creationStatements: data.creationStatements,
        category: data.category ?? null,
        contentType: data.contentType ?? 0,
        authorTags: data.authorTags ?? [],
        abstractText: data.abstractText ?? '',
        cover: data.cover ?? '',
        savedAt: new Date().toISOString()
    };
    if (!hasContent(draft)) return false;

    try {
        const value = JSON.stringify({ data: draft, expireAt: Date.now() + DRAFT_TTL_MS });
        localStorage.setItem(draftKey(userId, articleId), value);
        return true;
    } catch (error) {
        console.error('保存草稿失败:', error);
        return false;
    }
}

export function loadDraft(userId, articleId) {
    if (!userId) return null;
    try {
        const key = draftKey(userId, articleId);
        const stored = localStorage.getItem(key);
        if (!stored) return null;
        const { data, expireAt } = JSON.parse(stored);
        if (!Number.isFinite(expireAt) || Date.now() >= expireAt ||
            !data || typeof data !== 'object' || Array.isArray(data)) {
            localStorage.removeItem(key);
            return null;
        }
        return data;
    } catch (error) {
        console.error('加载草稿失败:', error);
        return null;
    }
}

export function clearDraft(userId, articleId) {
    if (!userId) return;
    try {
        localStorage.removeItem(draftKey(userId, articleId));
    } catch (error) {
        console.error('清除草稿失败:', error);
    }
}

export function hasDraft(userId, articleId) {
    return Boolean(hasContent(loadDraft(userId, articleId)));
}

export function isDraftNewer(draft, serverSavedAt) {
    if (!draft?.savedAt) return false;
    return !serverSavedAt || new Date(draft.savedAt) > new Date(serverSavedAt);
}

export function getDraftSavedAt(draft) {
    return draft?.savedAt ?? null;
}
