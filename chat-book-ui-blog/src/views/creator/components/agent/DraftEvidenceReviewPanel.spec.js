// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import DraftRevisionPanel from './DraftRevisionPanel.vue';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('@/router/index.js', () => ({ default: {} }));
vi.mock('@/utils/feedback.js', () => ({ notify: { success: vi.fn(), error: vi.fn() } }));

const original = '方案 A 将延迟降低 40%。';
const replacement = '固定负载下，方案 A 的 P95 延迟降低 40%。';
const prefix = '# 🧪 实验\n\n';
const missing = '所有云厂商都适用。';
const body = `${prefix}${original}\n\n${missing}`;
const evidence = [{ sourceId: '实验报告', version: 'v2', locator: '第 4 页', excerpt: replacement }];
const target = {
    startOffset: prefix.length,
    endOffset: prefix.length + original.length,
    claim: original,
    status: 'INSUFFICIENT',
    explanation: '原文只报告固定负载下的 P95。',
    evidence: [{ sourceId: '实验报告', version: 'v2', locator: '第 4 页', quote: replacement }]
};
const report = {
    draftId: 24,
    baseVersionNo: 3,
    evidenceFingerprint: 'original-fingerprint',
    findings: [target, { startOffset: body.indexOf(missing), endOffset: body.length, claim: missing,
        status: 'MISSING', explanation: '缺少各平台数据。', evidence: [] }]
};
const repair = {
    draftId: 24,
    baseVersionNo: 3,
    candidateVersionNo: 4,
    status: 'VERIFIED',
    content: `${prefix}${replacement}\n\n${missing}`,
    change: { before: original, after: replacement },
    review: { findings: [{ claim: replacement, status: 'SUPPORTED', explanation: '与资料一致。' }] }
};

function button(wrapper, name) {
    return wrapper.findAll('button').find(control => control.text() === name);
}

async function addEvidence(panel) {
    await button(panel, '添加资料摘录').trigger('click');
    const fieldset = panel.get('fieldset');
    const inputs = fieldset.findAll('input');
    await inputs[0].setValue(evidence[0].sourceId);
    await inputs[1].setValue(evidence[0].version);
    await inputs[2].setValue(evidence[0].locator);
    await fieldset.get('textarea').setValue(evidence[0].excerpt);
}

describe('Agent Studio evidence review', () => {
    let store;
    let panel;

    beforeEach(async () => {
        vi.resetAllMocks();
        const pinia = createPinia();
        setActivePinia(pinia);
        store = useAgentStudioStore();
        request.get.mockResolvedValue({ session: { id: 11 }, writingNotebook: { mode: 'WRITING' },
            draft: { draftId: 24, versionNo: 3, title: '实验结论', summary: '摘要', content: body } });
        await store.hydrateSession(11);
        panel = mount(DraftRevisionPanel, { global: { plugins: [pinia] } });
    });

    it('opts in to recording the independent review as book evidence', async () => {
        request.post.mockResolvedValueOnce({ ...report, archiveId: 'review-24' });
        await addEvidence(panel);
        await panel.get('input[type="checkbox"]').setValue(true);
        await button(panel, '审稿').trigger('click');
        await flushPromises();
        expect(request.post.mock.calls[0][1]).toMatchObject({ archiveForBook: true, baseVersionNo: 3 });
        expect(panel.text()).toContain('已保存为本版书稿依据');
    });

    it('reviews the active version, submits the same evidence and adopts only the verified version', async () => {
        request.post.mockResolvedValueOnce(report).mockResolvedValueOnce(repair).mockResolvedValueOnce(null);
        await addEvidence(panel);
        await button(panel, '审稿').trigger('click');
        await flushPromises();
        expect(panel.text()).toContain('待补证');
        expect(panel.text()).toContain('正文第 3 行');
        expect(panel.get('q').text()).toBe(replacement);

        await button(panel, '定点修复').trigger('click');
        await panel.get('.replacement-form textarea').setValue(replacement);
        await panel.get('.replacement-form').trigger('submit');
        await flushPromises();
        expect(panel.get('.repair-diff').text()).toContain(original);
        expect(panel.get('.repair-diff').text()).toContain(replacement);
        expect(panel.text()).toContain('候选 v4 待采用');
        expect(store.draft.content).toBe(body);
        expect(request.post.mock.calls.map(call => call[1])).toEqual([
            { sessionId: 11, draftId: 24, baseVersionNo: 3, evidence },
            { sessionId: 11, draftId: 24, baseVersionNo: 3, target, replacement,
                evidence, evidenceFingerprint: 'original-fingerprint' }
        ]);

        await button(panel, '采用候选').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenLastCalledWith('/agent/draft/version/adopt', {
            sessionId: 11, draftId: 24, baseVersionNo: 3, versionNo: 4
        });
        expect(store.draft).toMatchObject({ title: '实验结论', summary: '摘要', content: repair.content, versionNo: 4 });
        expect(panel.text()).toContain('已采用 v4');
        expect(panel.find('section[aria-label="审稿结果"]').exists()).toBe(false);
    });

    it('requires a new report when evidence changes and keeps an unresolved patch as a preview', async () => {
        request.post.mockResolvedValueOnce(report).mockResolvedValueOnce({ ...repair, candidateVersionNo: null,
            status: 'UNRESOLVED', review: { findings: [report.findings[1]] } });
        await addEvidence(panel);
        await button(panel, '审稿').trigger('click');
        await flushPromises();
        await button(panel, '定点修复').trigger('click');
        await panel.get('.replacement-form textarea').setValue(replacement);
        const input = panel.get('fieldset textarea');
        await input.setValue('其他资料');
        await panel.get('.replacement-form').trigger('submit');
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(panel.text()).toContain('资料已编辑');

        await input.setValue(replacement);
        await panel.get('.replacement-form').trigger('submit');
        await flushPromises();
        expect(panel.text()).toContain('复验未通过');
        expect(panel.text()).toContain('缺少各平台数据。');
        expect(panel.get('.repair-diff').text()).toContain(replacement);
        expect(button(panel, '采用候选')).toBeUndefined();
        expect(store.draft.versionNo).toBe(3);
    });

    it('ignores review responses from the previous session', async () => {
        let respond;
        request.post.mockReturnValueOnce(new Promise(resolve => { respond = resolve; }));
        await button(panel, '审稿').trigger('click');
        expect(panel.get('.review-status').text()).toBe('正在审稿…');
        request.get.mockResolvedValueOnce({ session: { id: 12 }, writingNotebook: { mode: 'WRITING' },
            draft: { draftId: 25, versionNo: 3, content: '另一个会话' } });
        await store.hydrateSession(12);
        respond(report);
        await flushPromises();

        expect(store.draftReview).toBeNull();
        expect(button(panel, '定点修复')).toBeUndefined();
        expect(store.draft.draftId).toBe(25);
    });
});
