// @vitest-environment jsdom

import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import DraftRevisionPanel from './DraftRevisionPanel.vue';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('@/router/index.js', () => ({ default: {} }));
vi.mock('@/utils/feedback.js', () => ({ notify: { success: vi.fn(), error: vi.fn(), warning: vi.fn() } }));

const catalogue = [{
    factId: 'p95-latency', scope: 'fixed-load', unit: 'ms', description: '固定负载实测 P95'
}];
const first = '固定负载下，P95 延迟为 40 ms。';
const second = '表中记为 40.0 ms。';
const body = `# 🧪 实验\n\n${first}\n${second}`;
const draft = { draftId: 24, versionNo: 3, content: body };
const proposals = [first, second].map((quote, index) => ({
    factId: catalogue[0].factId, scope: catalogue[0].scope, unit: catalogue[0].unit,
    value: index ? '40.0' : '40', versionNo: draft.versionNo,
    startOffset: body.indexOf(quote), endOffset: body.indexOf(quote) + quote.length, quote
}));
const report = {
    draftId: draft.draftId, versionNo: draft.versionNo, proposals,
    rejected: [{ index: 2, reason: 'VALUE_NOT_IN_QUOTE' }]
};
const originalClipboard = Object.getOwnPropertyDescriptor(navigator, 'clipboard');

function button(panel, text) {
    return panel.findAll('button').find(control => control.text() === text);
}

async function fillEntry(fieldset) {
    const inputs = fieldset.findAll('input');
    await inputs[0].setValue(catalogue[0].factId);
    await inputs[1].setValue(catalogue[0].scope);
    await inputs[2].setValue(catalogue[0].unit);
    await fieldset.get('textarea').setValue(catalogue[0].description);
}

describe('DraftFactProposalPanel', () => {
    let store;
    let revision;
    let panel;

    beforeEach(async () => {
        vi.resetAllMocks();
        const pinia = createPinia();
        store = useAgentStudioStore(pinia);
        request.get.mockResolvedValue({ session: { id: 11 }, writingNotebook: { mode: 'WRITING' }, draft });
        await store.hydrateSession(11);
        revision = mount(DraftRevisionPanel, { global: { plugins: [pinia], stubs: { RouterLink: RouterLinkStub } } });
        panel = revision.get('.fact-panel');
        await fillEntry(panel.get('fieldset'));
    });

    afterEach(() => {
        revision?.unmount();
        if (originalClipboard) Object.defineProperty(navigator, 'clipboard', originalClipboard);
        else delete navigator.clipboard;
    });

    it('copies only confirmed annotations for the active chapter', async () => {
        const writeText = vi.fn().mockResolvedValue();
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        request.post.mockResolvedValueOnce(report);
        await panel.get('form').trigger('submit');
        await flushPromises();

        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/draft/facts/propose',
            { sessionId: 11, draftId: 24, baseVersionNo: 3, catalogue }, { timeout: 120000 });
        expect(panel.get('.fact-status').text()).toContain('v3 有 2 条提议');
        expect(panel.findAll('blockquote').map(quote => quote.text())).toEqual([first, second]);
        expect(panel.text()).toContain('正文第 3 行');
        expect(panel.text()).toContain('原句中找不到完整数值');
        expect(panel.find('textarea[readonly]').exists()).toBe(false);

        await panel.findAll('input[type="checkbox"]')[1].setValue(true);
        const json = panel.get('textarea[readonly]').element.value;
        expect(JSON.parse(json)).toEqual([proposals[1]]);
        await button(panel, '复制已确认标注').trigger('click');
        await flushPromises();
        expect(writeText).toHaveBeenCalledExactlyOnceWith(json);
        expect(panel.text()).toContain('已复制确认的标注');

        await panel.findAll('input[type="checkbox"]')[1].setValue(false);
        expect(panel.find('textarea[readonly]').exists()).toBe(false);
    });

    it('removes export on catalogue edit and after adopting a candidate', async () => {
        request.post.mockResolvedValueOnce(report).mockResolvedValueOnce(report).mockResolvedValueOnce(null);
        await panel.get('form').trigger('submit');
        await flushPromises();
        await panel.get('input[type="checkbox"]').setValue(true);

        const scope = panel.get('fieldset').findAll('input')[1];
        await scope.setValue('burst-load');
        expect(panel.get('.fact-status').text()).toBe('事实目录已修改，请重新提议。');
        expect(panel.find('textarea[readonly]').exists()).toBe(false);

        await scope.setValue('fixed-load');
        await panel.get('form').trigger('submit');
        await flushPromises();
        await panel.get('input[type="checkbox"]').setValue(true);
        store.candidateDraft = { ...draft, title: '新版', versionNo: 4, baseVersionNo: 3 };
        await store.adoptCandidateVersion();
        await flushPromises();

        expect(store.draft.versionNo).toBe(4);
        expect(store.draftFactProposal).toBeNull();
        expect(panel.find('textarea[readonly]').exists()).toBe(false);
    });

    it('ignores a proposal response after switching sessions', async () => {
        let respond;
        request.post.mockReturnValueOnce(new Promise(resolve => { respond = resolve; }));
        await panel.get('form').trigger('submit');
        expect(panel.get('.fact-status').text()).toBe('正在查找数值标注…');
        expect(store.revisingDraft).toBe(true);
        request.get.mockResolvedValueOnce({ session: { id: 12 }, writingNotebook: { mode: 'WRITING' },
            draft: { draftId: 25, versionNo: 3, content: '另一份草稿。' } });
        await store.hydrateSession(12);
        respond(report);
        await flushPromises();

        expect(store.draftFactProposal).toBeNull();
        expect(store.revisingDraft).toBe(false);
        expect(panel.find('input[type="checkbox"]').exists()).toBe(false);
    });

    it('keeps the confirmed JSON accessible if the clipboard is unavailable', async () => {
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: undefined });
        request.post.mockResolvedValueOnce(report);
        await panel.get('form').trigger('submit');
        await flushPromises();
        await panel.get('input[type="checkbox"]').setValue(true);
        await button(panel, '复制已确认标注').trigger('click');
        await flushPromises();

        expect(panel.text()).toContain('请从上方文本框手动复制');
        expect(JSON.parse(panel.get('textarea[readonly]').element.value)).toEqual([proposals[0]]);
    });

    it('rejects a returned quote whose offsets do not match the active Markdown', async () => {
        request.post.mockResolvedValueOnce({ ...report, proposals: [{ ...proposals[0], startOffset: 0 }] });
        await panel.get('form').trigger('submit');
        await flushPromises();

        expect(panel.get('[role="alert"]').text()).toContain('无法在当前正文定位');
        expect(panel.find('input[type="checkbox"]').exists()).toBe(false);
    });
});
