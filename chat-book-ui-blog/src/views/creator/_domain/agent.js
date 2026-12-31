import request from '@/utils/http.js';
import { sessionRevision } from '@/utils/token.js';

export function getWritingPermissions() {
    return request.get('/agent/writing-permissions');
}

export function setWritingPermissions(approvalMode) {
    return request.put('/agent/writing-permissions', { approvalMode });
}

export async function stageProjectInputs(sessionId, attachments) {
    if (!attachments?.length) return;
    const account = sessionRevision();
    const files = await Promise.all(attachments.map(async file => ({ path: file.name, text: await file.text() })));
    if (account !== sessionRevision()) throw new Error('登录账号已变化');
    if (files.reduce((n, file) => n + file.text.length, 0) > 1_000_000) {
        throw new RangeError('项目资料总长度不能超过 100 万字符');
    }
    const result = await request.post('/agent/project-inputs', { sessionId, files });
    if (!result?.projectInputId) throw new Error('项目资料上传失败');
    return result.projectInputId;
}

export const AGENT_SCENE_TYPE = Object.freeze({
    DISCUSS: 'DISCUSS',
    LEARN: 'LEARN',
    DRAFT: 'DRAFT',
    EDIT: 'EDIT',
    CREATE: 'CREATE',
    OPTIMIZE: 'OPTIMIZE'
});

export const AGENT_ASSISTANT_ACTION = Object.freeze({
    ASK: 'ASK',
    TEACH: 'TEACH',
    SUGGEST_DRAFT: 'SUGGEST_DRAFT',
    GENERATE_DRAFT: 'GENERATE_DRAFT',
    EDIT_DRAFT: 'EDIT_DRAFT'
});

export const AGENT_DRAFT_READINESS = Object.freeze({
    NOT_READY: 'NOT_READY',
    PARTIAL: 'PARTIAL',
    READY: 'READY'
});

/** 读取可公开的厂商状态和部署默认模型。 */
export function getAgentModelProviders() {
    return request.get('/agent/models/providers');
}

/** 由服务端凭证获取指定厂商目录，响应包含目录来源与各模型思考档位。 */
export function getAgentModels(providerId) {
    return request.get('/agent/models', { params: { providerId } });
}

export function createAgentSession(params) {
    return request.post('/agent/session/create', params);
}

export function branchAgentSession(params) {
    return request.post('/agent/session/branch', params);
}

export function restoreAgentMessage(params) {
    return request.post('/agent/session/message/edit/restore', params);
}

export function deleteAgentSession(sessionId) {
    return request.delete('/agent/session/delete', { params: { sessionId } });
}

export function getAgentSessionDetail(sessionId, requestId) {
    return request.get('/agent/session/detail', {
        params: requestId ? { sessionId, requestId } : { sessionId }
    });
}

export function getAgentSessionPage(pageNo = 1, pageSize = 12, keyword = '', workspaceId = null) {
    return request.get('/agent/session/page', {
        params: { pageNo, pageSize, keyword, ...(workspaceId ? { workspaceId } : {}) }
    });
}

export function getAgentWorkspaces(pageNo, pageSize, keyword) {
    return request.get('/agent/session/workspaces', { params: { pageNo, pageSize, keyword } });
}

export function getAgentWorkspace(workspaceId) {
    return request.get('/agent/session/workspace', { params: { workspaceId } });
}

export function saveAgentWorkspace(title, workspaceId) {
    return workspaceId
        ? request.post('/agent/session/workspace/rename', { workspaceId, title })
        : request.post('/agent/session/workspace/create', { title });
}

export function deleteAgentWorkspace(workspaceId) {
    return request.delete('/agent/session/workspace', { params: { workspaceId } });
}

export function moveAgentSession(sessionId, workspaceId) {
    return request.post('/agent/session/move', { sessionId, workspaceId });
}

export function getWorkspaceContext(sessionId, articleId) {
    return request.get('/agent/session/context', { params: sessionId ? { sessionId } : { articleId } });
}

export function bindSessionArticle(sessionId, articleId) {
    return request.post('/agent/session/bind', { sessionId, articleId });
}

export function decideAgentTool(params) {
    return request.post('/agent/tools/decision', params, { timeout: 300000 });
}

export function isAgentToolAvailable(params) {
    return request.get('/agent/tools/available', { params });
}

export function extractArticleSummary(params) {
    return request.post('/agent/draft/summary', params, {
        timeout: 60000
    });
}

// 文档型计划会把完整 Markdown 放在唯一的素材条目里。
export function getWritingPlanMarkdown(plan) {
    const markdown = plan?.materials?.length === 1 ? plan.materials[0]?.trim() : '';
    return markdown && markdown.split(/\r?\n/, 1)[0].replace(/^#+\s*/, '').trim() === plan.goal ? markdown : '';
}

export function normalizeAgentDraft(source = {}) {
    return {
        articleId: source.articleId ?? null,
        draftId: source.draftId ?? null,
        versionNo: source.versionNo ?? source.currentVersionNo ?? source.candidateVersionNo ?? null,
        baseVersionNo: source.baseVersionNo ?? null,
        title: source.title ?? '',
        summary: source.summary ?? '',
        content: source.content ?? source.markdown ?? ''
    };
}

function decodeJsonStringFragment(value = '') {
    let candidate = value;
    while (candidate.length > 0) {
        try {
            return JSON.parse(`"${candidate}"`);
        } catch (error) {
            candidate = candidate.slice(0, -1);
        }
    }
    return '';
}

function extractDraftField(buffer = '', fieldName) {
    const matcher = new RegExp(`"${fieldName}"\\s*:\\s*"`, 'm');
    const match = matcher.exec(buffer);
    if (!match) {
        return '';
    }

    let rawValue = '';
    let consecutiveBackslashes = 0;
    for (let cursor = match.index + match[0].length; cursor < buffer.length; cursor += 1) {
        const char = buffer[cursor];
        if (char === '"' && consecutiveBackslashes % 2 === 0) {
            return decodeJsonStringFragment(rawValue);
        }
        rawValue += char;
        consecutiveBackslashes = char === '\\' ? consecutiveBackslashes + 1 : 0;
    }
    return decodeJsonStringFragment(rawValue);
}

export function buildStreamingDraftPreview(buffer = '') {
    const title = extractDraftField(buffer, 'title');
    const summary = extractDraftField(buffer, 'summary');
    const content = extractDraftField(buffer, 'content');
    if (!title && !summary && !content) {
        return null;
    }
    return normalizeAgentDraft({ title, summary, content });
}

export function normalizeSceneType(sceneType, fallback = AGENT_SCENE_TYPE.DISCUSS) {
    if (!sceneType) {
        return fallback;
    }
    const normalized = String(sceneType).toUpperCase();
    if (normalized === AGENT_SCENE_TYPE.CREATE) {
        return AGENT_SCENE_TYPE.DISCUSS;
    }
    if (normalized === AGENT_SCENE_TYPE.OPTIMIZE) {
        return AGENT_SCENE_TYPE.EDIT;
    }
    return Object.values(AGENT_SCENE_TYPE).includes(normalized) ? normalized : fallback;
}

export function normalizeDraftReadiness(value, fallback = AGENT_DRAFT_READINESS.NOT_READY) {
    if (!value) {
        return fallback;
    }
    const normalized = String(value).toUpperCase();
    return Object.values(AGENT_DRAFT_READINESS).includes(normalized) ? normalized : fallback;
}

export function normalizeAssistantAction(value, fallback = AGENT_ASSISTANT_ACTION.ASK) {
    if (!value) {
        return fallback;
    }
    const normalized = String(value).toUpperCase();
    return Object.values(AGENT_ASSISTANT_ACTION).includes(normalized) ? normalized : fallback;
}
