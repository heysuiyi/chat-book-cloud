// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import WritingPlanPanel from './WritingPlanPanel.vue';

const api = vi.hoisted(() => ({ save: vi.fn(), confirm: vi.fn() }));
vi.mock('@/views/creator/_domain/agent.js', () => ({
    saveAgentWritingPlan: api.save,
    confirmAgentWritingPlan: api.confirm
}));
vi.mock('@/store/agentStudio.js', () => ({ useAgentStudioStore: () => store }));
vi.mock('@/components/ui/UiButton.vue', () => ({
    default: { template: '<button><slot /></button>' }
}));

let store;
const button = (wrapper, text) => wrapper.findAll('button').find(item => item.text().includes(text));

describe('WritingPlanPanel', () => {
    beforeEach(() => {
        vi.clearAllMocks();
        store = reactive({
            sessionId: 11,
            chatting: false,
            writingNotebook: { mode: 'CHAT', planVersion: 2, plan: { goal: '原主题' } },
            applyWritingNotebook(next) { this.writingNotebook = next; }
        });
    });

    it('saves edits against the displayed revision, then confirms the saved revision', async () => {
        const saved = { mode: 'CHAT', planVersion: 3, plan: { goal: '新主题' } };
        api.save.mockResolvedValue(saved);
        api.confirm.mockResolvedValue({ ...saved, mode: 'WRITING' });
        const wrapper = mount(WritingPlanPanel);

        await wrapper.find('input').setValue('新主题');
        expect(button(wrapper, '确认').element.disabled).toBe(true);
        await button(wrapper, '保存修改').trigger('click');
        await flushPromises();

        expect(api.save).toHaveBeenCalledWith(expect.objectContaining({
            sessionId: 11, planVersion: 2, plan: expect.objectContaining({ goal: '新主题' })
        }));
        await button(wrapper, '确认 v3').trigger('click');
        await flushPromises();

        expect(api.confirm).toHaveBeenCalledWith({ sessionId: 11, planVersion: 3 });
        expect(wrapper.find('input').element.readOnly).toBe(true);
        expect(wrapper.find('summary').text()).toContain('写作 · v3');
    });

    it('keeps unsaved edits visible when a newer chat revision arrives', async () => {
        const wrapper = mount(WritingPlanPanel);
        await wrapper.find('input').setValue('暂未保存');
        store.writingNotebook = { mode: 'CHAT', planVersion: 3, plan: { goal: '聊天新版本' } };
        await flushPromises();

        expect(wrapper.find('input').element.value).toBe('暂未保存');
        expect(button(wrapper, '保存修改').element.disabled).toBe(true);
        await button(wrapper, '读取最新计划').trigger('click');
        expect(wrapper.find('input').element.value).toBe('聊天新版本');
    });
});
