// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import EditorAiPanel from './EditorAiPanel.vue';
import { assistEditorContent, getEditorConversation } from '@/views/creator/_domain/agent.js';

vi.mock('@/views/creator/_domain/agent.js', () => ({
    assistEditorContent: vi.fn(),
    getEditorConversation: vi.fn()
}));

it('shows the writing conversation and sends only the current editor action', async () => {
    getEditorConversation.mockResolvedValue({
        sessionId: 9,
        messages: [{ id: 12, role: 'USER', content: '文章写给后端新人。' }]
    });
    assistEditorContent.mockResolvedValue({ sessionId: 9, reply: '读者是后端新人。', result: '' });
    const wrapper = mount(EditorAiPanel, {
        props: {
            articleId: 84,
            sessionId: 9,
            editor: { state: { doc: {}, selection: { from: 1, to: 1 } }, getText: () => '当前文章正文' }
        }
    });
    try {
        await flushPromises();
        expect(getEditorConversation).toHaveBeenCalledWith(84, 9);
        expect(wrapper.text()).toContain('文章写给后端新人。');

        await wrapper.get('textarea').setValue('我们的读者是谁？');
        await wrapper.findAll('button').find(button => button.text() === '发送消息').trigger('click');
        await flushPromises();

        expect(assistEditorContent).toHaveBeenCalledWith(expect.objectContaining({
            articleId: 84, sessionId: 9, mode: 'CHAT', applyTarget: 'CHAT_ONLY',
            instruction: '我们的读者是谁？', content: '当前文章正文'
        }));
        expect(assistEditorContent.mock.calls[0][0]).not.toHaveProperty('history');
        expect(wrapper.text()).toContain('读者是后端新人。');
    } finally {
        wrapper.unmount();
    }
});
