// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { reactive } from 'vue';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import WritingPlanPanel from './WritingPlanPanel.vue';

const api = vi.hoisted(() => ({ save: vi.fn(), confirm: vi.fn(), generate: vi.fn() }));
vi.mock('@/views/creator/_domain/agent.js', () => ({
    saveAgentWritingPlan: api.save,
    confirmAgentWritingPlan: api.confirm,
    generateAgentWritingPlan: api.generate
}));
vi.mock('@/store/agentStudio.js', () => ({ useAgentStudioStore: () => store }));
vi.mock('@/store/agentModels.js', () => ({
    useAgentModelsStore: () => ({ requestSelection: { providerId: 'test' } })
}));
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

    it('shows the editable outline only after the user requests generation', async () => {
        store.hasMessages = true;
        store.writingNotebook = { mode: 'CHAT', planVersion: 0, plan: null };
        const generated = { mode: 'CHAT', planVersion: 1, plan: { goal: '城市骑行', outline: ['通勤路线'] } };
        api.generate.mockResolvedValue(generated);
        const actionTarget = document.createElement('div');
        const wrapper = mount(WritingPlanPanel, { props: { actionTarget } });

        expect(wrapper.find('details').exists()).toBe(false);
        expect(api.generate).not.toHaveBeenCalled();
        const generateAction = actionTarget.querySelector('button[aria-label="生成大纲"]');
        expect(generateAction).not.toBeNull();
        generateAction.click();
        await flushPromises();

        expect(api.generate).toHaveBeenCalledWith({
            sessionId: 11, planVersion: 0, modelSelection: { providerId: 'test' }
        });
        expect(wrapper.get('details').element.open).toBe(true);
        expect(wrapper.get('textarea').element.value).toBe('通勤路线');
    });

    it('opens the plan carried by a conversation completion', async () => {
        store.writingNotebook = { mode: 'CHAT', planVersion: 0, plan: null };
        const wrapper = mount(WritingPlanPanel);

        store.applyWritingNotebook({
            mode: 'CHAT', planVersion: 1, plan: { goal: '通勤骑行', outline: ['选路线', '看天气'] }
        });
        await flushPromises();

        expect(wrapper.get('details').element.open).toBe(true);
        expect(wrapper.get('textarea').element.value).toBe('选路线\n看天气');
        expect(api.generate).not.toHaveBeenCalled();
        expect(api.confirm).not.toHaveBeenCalled();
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
