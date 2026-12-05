import request from '@/utils/http.js';
import { buildRichTextEditorHtml } from '@/components/common/rich-text/content-pipeline.js';
import { ARTICLE_TYPE_ENUM, CREATION_STATEMENT_ENUM } from '@/constants';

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

export const SECTIONAL_FIRST_DRAFT_MODE = 'SECTIONAL';

const EDITOR_IMPORT_KEY = 'chat-book-agent-editor-import';
const EDITOR_GENERATION_KEY = 'chat-book-agent-editor-generation';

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

export function deleteAgentSession(sessionId) {
    return request.delete('/agent/session/delete', { params: { sessionId } });
}

export function getAgentSessionDetail(sessionId) {
    return request.get('/agent/session/detail', {
        params: { sessionId }
    });
}

/** 保存编辑时读取的版本，冲突由服务端拒绝。 */
export function saveAgentWritingPlan(payload) {
    return request.post('/agent/session/plan', payload);
}

export function generateAgentWritingPlan(payload) {
    return request.post('/agent/session/plan/generate', payload, { timeout: 120000 });
}

/** 冻结用户确认的已保存版本，进入写作状态。 */
export function confirmAgentWritingPlan(payload) {
    return request.post('/agent/session/plan/confirm', payload);
}

export function getAgentSessionPage(pageNo = 1, pageSize = 12, keyword = '') {
    return request.get('/agent/session/page', {
        params: { pageNo, pageSize, keyword }
    });
}

export function chatWithAgent(params) {
    return request.post('/agent/session/chat', params, {
        timeout: 60000
    });
}

export function generateAgentDraft(params) {
    return request.post('/agent/draft/generate', params, {
        timeout: 60000
    });
}

/** 以已加载的草稿版本发起润色或多步改写，返回独立的候选版本。 */
export function optimizeAgentDraft(params) {
    return request.post('/agent/draft/optimize', params, {
        timeout: params.editMode === 'REWRITE' ? 300000 : 60000
    });
}

export function reviewAgentDraft(params) {
    return request.post('/agent/draft/review', params, { timeout: 120000 });
}

export function proposeAgentDraftFacts(params) {
    return request.post('/agent/draft/facts/propose', params, { timeout: 120000 });
}

export function repairAgentDraft(params) {
    return request.post('/agent/draft/review/repair', params, { timeout: 120000 });
}

export function prepareProjectCandidate(params) {
    return request.post('/agent/draft/project/candidate/prepare', params, { timeout: 300000 });
}

export function confirmProjectCandidate(params) {
    return request.post('/agent/draft/project/candidate/confirm', params);
}

export function decideAgentTool(params) {
    return request.post('/agent/tools/decision', params, { timeout: 300000 });
}

export function isAgentToolAvailable(params) {
    return request.get('/agent/tools/available', { params });
}

/** 明确提交显示给用户的候选版本与其基准。 */
export function adoptAgentDraftVersion(params) {
    return request.post('/agent/draft/version/adopt', params);
}

export function extractArticleSummary(params) {
    return request.post('/agent/draft/summary', params, {
        timeout: 60000
    });
}

export function assistEditorContent(params) {
    return request.post('/agent/editor/assist', params, {
        timeout: 60000
    });
}

export function normalizeAgentDraft(source = {}) {
    return {
        articleId: source.articleId ?? null,
        draftId: source.draftId ?? null,
        versionNo: source.versionNo ?? source.currentVersionNo ?? source.candidateVersionNo ?? null,
        baseVersionNo: source.baseVersionNo ?? null,
        title: source.title ?? '',
        summary: source.summary ?? '',
        content: source.content ?? ''
    };
}

export function saveAgentDraftImport(draft) {
    if (typeof window === 'undefined' || !draft) {
        return false;
    }

    const normalized = normalizeAgentDraft(draft);
    const payload = {
        title: normalized.title,
        content: buildRichTextEditorHtml(normalized.content, 'markdown'),
        abstractText: normalized.summary,
        category: null,
        contentType: 0,
        authorTags: [],
        articleType: ARTICLE_TYPE_ENUM.ORIGINAL,
        creationStatements: [CREATION_STATEMENT_ENUM.AI_ASSISTED],
        cover: '',
        savedAt: new Date().toISOString()
    };

    window.sessionStorage.setItem(EDITOR_IMPORT_KEY, JSON.stringify(payload));
    return true;
}

export function saveAgentGenerationIntent(intent) {
    if (typeof window === 'undefined' || !intent?.sessionId || !intent?.planVersion) {
        return false;
    }

    const payload = {
        sessionId: Number(intent.sessionId),
        planVersion: Number(intent.planVersion),
        ...(intent.approvalId ? { approvalId: intent.approvalId } : {}),
        ...(intent.generationMode === SECTIONAL_FIRST_DRAFT_MODE ? { generationMode: intent.generationMode } : {}),
        source: intent.source || 'agent-studio',
        createdAt: intent.createdAt || new Date().toISOString()
    };

    window.sessionStorage.setItem(EDITOR_GENERATION_KEY, JSON.stringify(payload));
    return true;
}

export function loadAgentGenerationIntent() {
    if (typeof window === 'undefined') {
        return null;
    }

    const raw = window.sessionStorage.getItem(EDITOR_GENERATION_KEY);
    if (!raw) {
        return null;
    }

    try {
        const payload = JSON.parse(raw);
        if (!payload?.sessionId || !payload?.planVersion) {
            clearAgentGenerationIntent();
            return null;
        }
        return payload;
    } catch (error) {
        console.error('Failed to parse agent generation payload:', error);
        clearAgentGenerationIntent();
        return null;
    }
}

export function loadAgentDraftImport() {
    if (typeof window === 'undefined') {
        return null;
    }

    const raw = window.sessionStorage.getItem(EDITOR_IMPORT_KEY);
    if (!raw) {
        return null;
    }

    try {
        return JSON.parse(raw);
    } catch (error) {
        console.error('Failed to parse agent editor import payload:', error);
        clearAgentDraftImport();
        return null;
    }
}

export function clearAgentDraftImport() {
    if (typeof window === 'undefined') {
        return;
    }
    window.sessionStorage.removeItem(EDITOR_IMPORT_KEY);
}

export function clearAgentGenerationIntent() {
    if (typeof window === 'undefined') {
        return;
    }
    window.sessionStorage.removeItem(EDITOR_GENERATION_KEY);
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
