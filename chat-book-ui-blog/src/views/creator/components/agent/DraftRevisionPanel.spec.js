// @vitest-environment jsdom

import { mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import DraftRevisionPanel from './DraftRevisionPanel.vue';

let store;
vi.mock('@/store/agentStudio.js', () => ({ useAgentStudioStore: () => store }));
vi.mock('@/components/common/rich-text/content-pipeline.js', () => ({ buildRichTextHtml: value => value }));
vi.mock('@/components/common/rich-text/RichTextViewer.vue', () => ({ default: { template: '<div />' } }));

describe('DraftRevisionPanel', () => {
    beforeEach(() => {
        store = reactive({
            writingNotebook: { mode: 'WRITING' },
            draft: { draftId: 24, versionNo: 3 },
            candidateDraft: null,
            optimizeCurrentDraft: vi.fn(),
            adoptCandidateVersion: vi.fn()
        });
    });

    it('dispatches simple polish and complex rewrite as distinct tasks', async () => {
        const panel = mount(DraftRevisionPanel);
        await panel.find('textarea').setValue('调整文章');
        await panel.find('form').trigger('submit');
        await panel.findAll('button')[1].trigger('click');

        expect(store.optimizeCurrentDraft.mock.calls).toEqual([
            ['调整文章', 'POLISH'], ['调整文章', 'REWRITE']
        ]);
    });

    it('shows the candidate with its own base revision', () => {
        store.candidateDraft = { title: '修改稿', versionNo: 6, baseVersionNo: 3 };
        const panel = mount(DraftRevisionPanel);

        expect(panel.text()).toContain('候选 v6 · 基于 v3');
    });

    it('does not show editing tools during chat', () => {
        store.writingNotebook.mode = 'CHAT';
        expect(mount(DraftRevisionPanel).find('form').exists()).toBe(false);
    });
});
