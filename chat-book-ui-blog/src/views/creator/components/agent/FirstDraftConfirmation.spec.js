// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import FirstDraftConfirmation from './FirstDraftConfirmation.vue';

const confirmPlan = vi.hoisted(() => vi.fn());
vi.mock('@/views/creator/_domain/agent.js', () => ({ confirmAgentWritingPlan: confirmPlan }));
vi.mock('@/store/agentStudio.js', () => ({ useAgentStudioStore: () => store }));
vi.mock('@/components/ui/UiOverlay.vue', () => ({
    default: { template: '<div><slot/><slot name="footer"/></div>' }
}));

let store;
const button = (wrapper, label) => wrapper.findAll('button').find(item => item.text() === label);

describe('FirstDraftConfirmation', () => {
    beforeEach(() => {
        confirmPlan.mockReset();
        store = {
            sessionId: 11,
            writingNotebook: { mode: 'CHAT', planVersion: 3, plan: { goal: '城市骑行' } },
            createDraftFromSession: vi.fn(),
            applyWritingNotebook(next) { this.writingNotebook = next; }
        };
    });

    function mountDialog() {
        return mount(FirstDraftConfirmation, { props: { proposal: { sessionId: 11, planVersion: 3 } } });
    }

    it('confirms the exact plan version before starting generation and ignores a duplicate click', async () => {
        let resolve;
        confirmPlan.mockReturnValue(new Promise(done => { resolve = done; }));
        const wrapper = mountDialog();
        await button(wrapper, '确认首稿').trigger('click');
        await button(wrapper, '确认并生成').trigger('click');
        await button(wrapper, '确认并生成').trigger('click');
        expect(confirmPlan).toHaveBeenCalledExactlyOnceWith({ sessionId: 11, planVersion: 3 });
        expect(store.createDraftFromSession).not.toHaveBeenCalled();

        resolve({ ...store.writingNotebook, mode: 'WRITING' });
        await flushPromises();

        expect(store.createDraftFromSession).toHaveBeenCalledOnce();
    });

    it('closes on cancel with no generation or plan confirmation', async () => {
        const wrapper = mountDialog();
        await button(wrapper, '确认首稿').trigger('click');
        await button(wrapper, '取消').trigger('click');

        expect(button(wrapper, '确认并生成')).toBeUndefined();
        expect(confirmPlan).not.toHaveBeenCalled();
        expect(store.createDraftFromSession).not.toHaveBeenCalled();
    });

    it.each(['sessionId', 'planVersion'])('ignores confirmation after %s changes', async (field) => {
        let resolve;
        const previous = store.writingNotebook;
        confirmPlan.mockReturnValue(new Promise(done => { resolve = done; }));
        const wrapper = mountDialog();
        await button(wrapper, '确认首稿').trigger('click');
        await button(wrapper, '确认并生成').trigger('click');
        if (field === 'sessionId') store.sessionId = 12;
        else store.writingNotebook = { ...previous, planVersion: 4 };

        resolve({ ...previous, mode: 'WRITING' });
        await flushPromises();

        expect(store.writingNotebook.mode).toBe('CHAT');
        expect(store.createDraftFromSession).not.toHaveBeenCalled();
    });

    it('starts from a plan that the author already confirmed', async () => {
        store.writingNotebook.mode = 'WRITING';
        const wrapper = mountDialog();
        await button(wrapper, '确认首稿').trigger('click');
        await button(wrapper, '确认并生成').trigger('click');

        expect(confirmPlan).not.toHaveBeenCalled();
        expect(store.createDraftFromSession).toHaveBeenCalledOnce();
    });
});
