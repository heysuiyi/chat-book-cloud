// @vitest-environment jsdom

import { DOMWrapper, flushPromises, mount } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import ProjectCandidateDialog from './ProjectCandidateDialog.vue';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('@/router/index.js', () => ({ default: {} }));
vi.mock('@/utils/feedback.js', () => ({ notify: { success: vi.fn(), error: vi.fn() } }));

const prepareUrl = '/agent/draft/project/candidate/prepare';
const confirmUrl = '/agent/draft/project/candidate/confirm';
const confirmation = { draftId: 24, baseVersionNo: 3, candidateVersionNo: 4 };
const prepared = {
    confirmationId: 'confirm-24',
    preview: {
        collection: { status: 'COMPLETE' },
        candidate: { title: '候选', content: '候选正文' },
        review: { findings: [{ status: 'INSUFFICIENT', claim: '候选正文', explanation: '缺少对照。', evidence: [] }] },
        evidence: [{ sourceId: 'source', version: 'sha256:abc', locator: 'notes.md#utf16=0-2', excerpt: '资料' }]
    }
};

function deferred() {
    let resolve;
    const promise = new Promise(done => { resolve = done; });
    return { promise, resolve };
}

function button(root, label) {
    const control = root.findAll('button').find(item => item.text() === label);
    expect(control, label).toBeDefined();
    return control;
}

describe('project candidate confirmation', () => {
    let store;
    let wrapper;
    let body;
    let originalShow;
    let originalClose;

    beforeEach(async () => {
        vi.resetAllMocks();
        originalShow = HTMLDialogElement.prototype.showModal;
        originalClose = HTMLDialogElement.prototype.close;
        HTMLDialogElement.prototype.showModal = function () {
            this.open = true;
            this.querySelector('button')?.focus();
        };
        HTMLDialogElement.prototype.close = function () { this.open = false; };
        const pinia = createPinia();
        setActivePinia(pinia);
        store = useAgentStudioStore();
        request.get.mockResolvedValue({
            session: { id: 11 }, writingNotebook: { mode: 'WRITING', plan: { outline: ['背景'] } },
            draft: { draftId: 24, versionNo: 3, title: '原稿', content: '原正文' }
        });
        await store.hydrateSession(11);
        wrapper = mount(ProjectCandidateDialog, {
            attachTo: document.body, props: { instruction: '按资料修订' }, global: { plugins: [pinia] }
        });
        body = new DOMWrapper(document.body);
    });

    afterEach(() => {
        wrapper.unmount();
        HTMLDialogElement.prototype.showModal = originalShow;
        HTMLDialogElement.prototype.close = originalClose;
    });

    async function openAndPrepare() {
        await button(wrapper, '项目资料').trigger('click');
        const input = body.get('dialog input[type="file"]');
        Object.defineProperty(input.element, 'files', {
            value: [{ name: 'notes.md', text: async () => '资料' }]
        });
        await input.trigger('change');
        await button(body, '生成预览').trigger('click');
        await flushPromises();
    }

    it('shows review before saving, suppresses duplicate confirmation and uses existing adoption', async () => {
        const waiting = deferred();
        request.post.mockResolvedValueOnce(prepared).mockReturnValueOnce(waiting.promise).mockResolvedValueOnce({});
        await openAndPrepare();
        expect(request.post).toHaveBeenCalledWith(prepareUrl, {
            sessionId: 11, draftId: 24, baseVersionNo: 3,
            project: { projectId: '11', files: [{ path: 'notes.md', text: '资料' }],
                plan: { goal: '按资料修订', outline: ['背景'] } }
        }, { timeout: 300000 });
        expect(body.get('dialog').text()).toContain('依据不足');
        expect(store.candidateDraft).toBeNull();

        const save = button(body, '确认保存');
        await save.trigger('click');
        await save.trigger('click');
        expect(request.post.mock.calls.filter(([url]) => url === confirmUrl)).toEqual([
            [confirmUrl, { sessionId: 11, confirmationId: 'confirm-24' }]
        ]);
        waiting.resolve(confirmation);
        await flushPromises();
        expect(store.draft.versionNo).toBe(3);
        expect(store.candidateDraft.versionNo).toBe(4);
        expect(body.get('dialog').text()).toContain('候选 v4 已保存');
        await button(body, '采用候选').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenLastCalledWith('/agent/draft/version/adopt', {
            sessionId: 11, draftId: 24, baseVersionNo: 3, versionNo: 4
        });
        expect(store.draft.content).toBe('候选正文');
        expect(body.find('dialog').exists()).toBe(false);
    });

    it('discards a late preview on cancellation and restores focus', async () => {
        const waiting = deferred();
        request.post.mockReturnValueOnce(waiting.promise);
        await openAndPrepare();
        await body.get('dialog').trigger('cancel');
        await flushPromises();
        waiting.resolve(prepared);
        await flushPromises();
        expect(body.find('dialog').exists()).toBe(false);
        expect(document.activeElement).toBe(button(wrapper, '项目资料').element);
        expect(store.projectCandidate).toBeNull();
        expect(request.post).toHaveBeenCalledTimes(1);
    });

    it('does not attach an old confirmation to a different session', async () => {
        const waiting = deferred();
        request.post.mockResolvedValueOnce(prepared).mockReturnValueOnce(waiting.promise);
        await openAndPrepare();
        await button(body, '确认保存').trigger('click');

        request.get.mockResolvedValue({
            session: { id: 12 }, writingNotebook: { mode: 'WRITING' }, draft: { draftId: 25, versionNo: 1, content: '另一个草稿' }
        });
        await store.hydrateSession(12);
        waiting.resolve(confirmation);
        await flushPromises();

        expect(store.candidateDraft).toBeNull();
        expect(store.draft.draftId).toBe(25);
        expect(body.find('dialog').exists()).toBe(false);
    });

    it('requires a fresh preview when the base version changes', async () => {
        request.post.mockResolvedValueOnce(prepared);
        await openAndPrepare();
        store.draft = { ...store.draft, versionNo: 5 };
        await button(body, '确认保存').trigger('click');
        expect(body.get('[role="alert"]').text()).toContain('草稿版本已变化');
        expect(request.post).toHaveBeenCalledTimes(1);
    });
});
