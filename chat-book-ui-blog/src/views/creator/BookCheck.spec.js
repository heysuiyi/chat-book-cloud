// @vitest-environment jsdom

import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import BookCheck from './BookCheck.vue';

vi.mock('@/utils/http.js', () => ({ default: { post: vi.fn() } }));

const target = {
    factId: 'p95-latency', scope: 'fixed-load', unit: 'ms', value: '40', versionNo: 3,
    startOffset: 3, endOffset: 24, quote: '固定负载 P95 延迟为 40 ms。📨'
};
const other = {
    ...target, value: '45', versionNo: 5, startOffset: 0, endOffset: 19, quote: '固定负载 P95 延迟为 45 ms。'
};
const manifest = {
    bookId: 'latency', title: '延迟实验',
    glossary: [{ termId: 'p95', name: 'P95', definition: '第 95 百分位' }],
    sources: [{ sourceId: 'measurements', version: 'v2' }],
    chapters: [
        { chapterId: 'experiment', title: '实验记录', draftId: 24, versionNo: 3,
            terms: [{ termId: 'p95', revision: 'pinned-term' }] },
        { chapterId: 'summary', title: '汇总', draftId: 25, versionNo: 5, facts: [other],
            prerequisites: [{ chapterId: 'experiment', draftId: 24, versionNo: 3 }] }
    ]
};
const report = { ready: false, issues: [], factConflicts: [{
    factId: target.factId, scope: target.scope, unit: target.unit,
    occurrences: [
        { ...target, chapterId: 'experiment', draftId: 24 },
        { ...other, chapterId: 'summary', draftId: 25 }
    ]
}] };
const passed = { ready: true, issues: [], factConflicts: [] };
const editionId = 'cc6ea636-a615-4e57-831d-3419a042fa6b';
const changed = { ready: false, factConflicts: [], issues: [
    { chapterId: 'summary', code: 'CHAPTER_CHANGED', referenceId: 'experiment', expected: '24@3', actual: '24@4' },
    { chapterId: 'notes', code: 'CHAPTER_RECHECK_REQUIRED', referenceId: 'summary' }
] };
const recheckContext = { book: { bookId: 'latency' }, sessionId: 12, planVersion: 2 };
const reviewTarget = { ...recheckContext, chapterId: 'summary', draftId: 25, baseVersionNo: 5 };
const prerequisite = { chapterId: 'experiment', draftId: 24, versionNo: 4 };
const prerequisiteBody = '📨\r\n新版原句。\r\n说明。';
const reviewReceipt = { bookId: 'latency', chapterId: 'summary', report: {
    draftId: 25, baseVersionNo: 5, findings: [{
        status: 'INSUFFICIENT', claim: '仍用旧定义。', startOffset: 7, endOffset: 13, explanation: '前置章定义已变化。',
        evidence: [{ version: '4', locator: 'draft:24#utf16=4-9', quote: '新版原句。' }]
    }]
} };

describe('BookCheck', () => {
    let page;

    beforeEach(() => {
        vi.resetAllMocks();
        page = mount(BookCheck, { global: { stubs: { RouterLink: RouterLinkStub } } });
    });

    afterEach(() => page.unmount());

    async function loadManifest(value = manifest) {
        await page.get('#book-manifest').setValue(JSON.stringify(value));
    }

    async function importFacts(facts, chapter = 'experiment') {
        await page.get('#book-chapter').setValue(chapter);
        await page.get('#book-facts').setValue(JSON.stringify(facts));
        await page.get('.import-form').trigger('submit');
    }

    function freezeButton() {
        return page.findAll('button').find(button => button.text() === '冻结书稿');
    }

    it('loads a local manifest into the editor without sending it for review', async () => {
        const picker = page.get('input[type="file"]');
        const content = JSON.stringify(manifest);
        Object.defineProperty(picker.element, 'files', {
            value: [{ text: async () => '\uFEFF' + content }]
        });
        await picker.trigger('change');
        await flushPromises();
        expect(page.get('#book-manifest').element.value).toBe(content);
        expect(page.text()).toContain('《延迟实验》 · 2 章');
        expect(request.post).not.toHaveBeenCalled();
    });

    it('merges an exported facts array, preserves manifest metadata and shows both original quotes', async () => {
        await loadManifest();
        await importFacts([target]);
        expect(page.text()).toContain('已向「实验记录」并入 1 条标注');
        await importFacts([target]);
        expect(page.text()).toContain('这些标注已在清单中');
        expect(request.post).not.toHaveBeenCalled();

        request.post.mockResolvedValueOnce(report);
        await page.get('form').trigger('submit');
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/book/check', {
            ...manifest, chapters: [{ ...manifest.chapters[0], facts: [target] }, manifest.chapters[1]]
        });

        const results = page.get('[aria-labelledby="book-fact-conflicts"]');
        expect(results.text()).toContain('实验记录 · 40 ms');
        expect(results.text()).toContain('汇总 · 45 ms');
        expect(results.text()).toContain('草稿 24 · v3 · 位置 3–24');
        expect(results.text()).toContain('草稿 25 · v5 · 位置 0–19');
        expect(results.findAll('blockquote').map(quote => quote.text())).toEqual([target.quote, other.quote]);
        expect(freezeButton().element.disabled).toBe(true);
    });

    it('rejects a whole import when any fact is for a different chapter version', async () => {
        await loadManifest();
        const draft = page.get('#book-manifest').element.value;
        await importFacts([target, { ...target, versionNo: 2 }]);
        expect(page.get('#book-facts-error').text()).toContain('第 2 条标注与「实验记录」的 v3 不匹配');
        expect(page.get('#book-manifest').element.value).toBe(draft);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('identifies invalid manifest data before sending a request', async () => {
        await loadManifest({ ...manifest, chapters: [manifest.chapters[0], manifest.chapters[0]] });
        await page.get('form').trigger('submit');
        expect(page.get('#book-manifest-error').text()).toContain('唯一的章节 ID');
        expect(page.get('#book-manifest').attributes('aria-invalid')).toBe('true');
        expect(request.post).not.toHaveBeenCalled();
    });

    it('discards late check results after a manifest edit', async () => {
        await loadManifest();
        let finish;
        request.post.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
        await page.get('form').trigger('submit');
        expect(page.get('.check-status').text()).toBe('正在检查书稿…');
        await loadManifest({ ...manifest, title: '新版清单' });
        finish(report);
        await flushPromises();
        expect(page.find('#book-fact-conflicts').exists()).toBe(false);
        expect(page.get('.check-status').text()).toBe('');

        request.post.mockResolvedValueOnce({ ready: true, issues: [], factConflicts: [] });
        await page.get('form').trigger('submit');
        await flushPromises();
        expect(page.get('.check-status').text()).toBe('书稿检查通过。');
        expect(request.post).toHaveBeenLastCalledWith('/article/book/check', { ...manifest, title: '新版清单' });
    });

    it('identifies the chapter and issue when the server rejects an anchor', async () => {
        await loadManifest();
        request.post.mockResolvedValueOnce({ ready: false, factConflicts: [],
            issues: [{ chapterId: 'summary', code: 'FACT_ANCHOR_MISMATCH', referenceId: 'p95-latency' }] });
        await page.get('form').trigger('submit');
        await flushPromises();

        const results = page.get('[aria-labelledby="book-issues"]');
        expect(results.text()).toContain('汇总 · 数值标注与原句位置不符');
        expect(results.text()).toContain('p95-latency');
    });

    async function openDirectRecheck() {
        await loadManifest();
        request.post.mockResolvedValueOnce(changed);
        await page.get('form').trigger('submit');
        await flushPromises();
        const issues = page.get('[aria-labelledby="book-issues"]');
        expect(issues.findAll('button').map(button => button.text())).toEqual(['对照前置章复验']);
        await issues.get('button').trigger('click');
        const panel = page.get('[aria-labelledby="book-chapter-recheck"]');
        await panel.get('#book-recheck-context').setValue(JSON.stringify(recheckContext));
        return panel;
    }

    it('loads the adopted source, sends its original UTF-16 range and shows both sides of the recheck', async () => {
        const panel = await openDirectRecheck();
        expect(panel.text()).toContain('复验「汇总」v5');
        expect(panel.text()).toContain('前置章节「实验记录」v4');

        request.post.mockResolvedValueOnce({ ...prerequisite, content: prerequisiteBody });
        await panel.get('form').trigger('submit');
        await flushPromises();
        expect(request.post).toHaveBeenLastCalledWith('/agent/book/draft/recheck/source',
            { ...reviewTarget, source: prerequisite });

        const sourceInput = panel.get('#book-recheck-source');
        sourceInput.element.setSelectionRange(1, 4);
        await panel.findAll('form').at(-1).trigger('submit');
        expect(panel.get('[role="alert"]').text()).toContain('完整');
        expect(request.post).toHaveBeenCalledTimes(2);

        const start = sourceInput.element.value.indexOf('新版原句。');
        sourceInput.element.setSelectionRange(start, start + '新版原句。'.length);
        await sourceInput.trigger('select');
        request.post.mockResolvedValueOnce(reviewReceipt);
        await panel.findAll('form').at(-1).trigger('submit');
        await flushPromises();
        expect(request.post).toHaveBeenLastCalledWith('/agent/book/draft/recheck',
            { ...reviewTarget, excerpts: [{ ...prerequisite, startOffset: 4, endOffset: 9 }] });
        expect(panel.text()).toContain('依据不足');
        expect(panel.text()).toContain('仍用旧定义。');
        expect(panel.text()).toContain('新版原句。');
        expect(panel.text()).toContain('前置版 v4');
        expect(freezeButton().element.disabled).toBe(true);
    });

    it('discards late recheck results after a manifest edit', async () => {
        const panel = await openDirectRecheck();
        request.post.mockResolvedValueOnce({ ...prerequisite, content: prerequisiteBody });
        await panel.get('form').trigger('submit');
        await flushPromises();
        const sourceInput = panel.get('#book-recheck-source');
        sourceInput.element.setSelectionRange(3, 8);
        await sourceInput.trigger('select');
        let resolve;
        request.post.mockReturnValueOnce(new Promise(result => { resolve = result; }));
        await panel.findAll('form').at(-1).trigger('submit');
        expect(panel.get('[role="status"]').text()).toBe('正在复验章稿…');

        await loadManifest({ ...manifest, title: '新的书稿清单' });
        resolve(reviewReceipt);
        await flushPromises();
        expect(page.find('#book-chapter-recheck').exists()).toBe(false);
        expect(page.text()).not.toContain('仍用旧定义。');
    });

    it('requires a new book check when the source response has moved to another version', async () => {
        const panel = await openDirectRecheck();
        request.post.mockResolvedValueOnce({ ...prerequisite, versionNo: 5, content: prerequisiteBody });
        await panel.get('form').trigger('submit');
        await flushPromises();
        expect(panel.get('[role="alert"]').text()).toContain('前置章稿与本次检查的版本不符');
        expect(panel.find('#book-recheck-source').exists()).toBe(false);
    });

    it('freezes the checked snapshot once and retains its receipt when the editor advances', async () => {
        const checked = { ...manifest, chapters: [manifest.chapters[0]] };
        const receipt = { editionId, sha256: 'a'.repeat(64), manuscript: checked };
        await loadManifest(checked);
        expect(freezeButton().element.disabled).toBe(true);
        let saved;
        request.post.mockResolvedValueOnce(passed).mockReturnValueOnce(new Promise(resolve => { saved = resolve; }));
        await page.get('form').trigger('submit');
        await flushPromises();
        expect(freezeButton().element.disabled).toBe(false);
        await freezeButton().trigger('click');
        await freezeButton().trigger('click');
        expect(request.post.mock.calls).toEqual([
            ['/article/book/check', checked], ['/article/book/editions', checked]
        ]);

        await loadManifest({ ...checked, title: '新书稿' });
        saved(receipt);
        await flushPromises();
        expect(page.get('#book-frozen').text()).toBe('已冻结《延迟实验》');
        expect(page.findAllComponents(RouterLinkStub).at(-1).props('to'))
            .toEqual({ name: 'BookEdition', params: { editionId } });
        expect(freezeButton().element.disabled).toBe(true);
    });

    it('requires a new check after the server rejects a changed draft during freezing', async () => {
        await loadManifest();
        request.post.mockResolvedValueOnce(passed).mockRejectedValueOnce(new Error('书稿清单存在待复查问题'));
        await page.get('form').trigger('submit');
        await flushPromises();
        await freezeButton().trigger('click');
        await flushPromises();
        expect(page.get('[role="alert"]').text()).toBe('书稿清单存在待复查问题');
        expect(page.find('#book-frozen').exists()).toBe(false);
        expect(freezeButton().element.disabled).toBe(true);
    });
});
