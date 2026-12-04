import request from '@/utils/http.js';

const factFields = ['factId', 'scope', 'unit', 'value', 'versionNo', 'startOffset', 'endOffset', 'quote'];
const hasText = value => typeof value === 'string' && Boolean(value.trim());
const isVersion = value => Number.isInteger(value) && value > 0;

function readJson(text, label) {
    try {
        return JSON.parse(text);
    } catch {
        throw new Error(`${label}不是有效的 JSON。`);
    }
}

export function parseBookManifest(text) {
    const manifest = readJson(text, '书稿清单');
    if (!hasText(manifest?.bookId) || !hasText(manifest.title) || !Array.isArray(manifest.chapters)
        || !manifest.chapters.length) {
        throw new Error('书稿清单须包含书稿 ID、标题和章节。');
    }

    const chapterIds = new Set();
    for (const chapter of manifest.chapters) {
        if (!hasText(chapter?.chapterId) || !hasText(chapter.title) || !isVersion(chapter.draftId)
            || !isVersion(chapter.versionNo) || chapterIds.has(chapter.chapterId)) {
            throw new Error('每章须包含唯一的章节 ID、标题、草稿 ID 和版本。');
        }
        if (chapter.facts != null && !Array.isArray(chapter.facts)) {
            throw new Error(`「${chapter.title}」的 facts 必须是数组。`);
        }
        chapterIds.add(chapter.chapterId);
    }
    return manifest;
}

function factKey(fact) {
    return JSON.stringify(factFields.map(field => fact?.[field]));
}

export function mergeChapterFacts(manifest, chapterId, text) {
    const chapter = manifest.chapters.find(item => item.chapterId === chapterId);
    if (!chapter) throw new Error('请选择标注所属的章节。');
    const incoming = readJson(text, '章节标注');
    if (!Array.isArray(incoming) || !incoming.length) {
        throw new Error('请粘贴已确认标注的 JSON 数组。');
    }

    const facts = [...(chapter.facts ?? [])];
    const keys = new Set(facts.map(factKey));
    for (const [index, fact] of incoming.entries()) {
        if (!hasText(fact?.factId) || !hasText(fact.scope) || !hasText(fact.unit) || !hasText(fact.value)
            || !hasText(fact.quote) || !Number.isInteger(fact.startOffset) || !Number.isInteger(fact.endOffset)
            || fact.startOffset < 0 || fact.endOffset - fact.startOffset !== fact.quote.length) {
            throw new Error(`第 ${index + 1} 条标注缺少事实字段或有效的原句位置。`);
        }
        if (fact.versionNo !== chapter.versionNo) {
            throw new Error(`第 ${index + 1} 条标注与「${chapter.title}」的 v${chapter.versionNo} 不匹配。`);
        }
        const key = factKey(fact);
        if (!keys.has(key)) {
            facts.push(fact);
            keys.add(key);
        }
    }

    return {
        added: facts.length - (chapter.facts?.length ?? 0),
        manifest: { ...manifest, chapters: manifest.chapters.map(item => item === chapter ? { ...item, facts } : item) }
    };
}

export function checkBookManuscript(manifest) {
    return request.post('/article/book/check', manifest);
}
