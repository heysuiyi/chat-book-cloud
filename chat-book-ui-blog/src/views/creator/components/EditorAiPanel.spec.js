// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import EditorAiPanel from './EditorAiPanel.vue';
import MessageComposer from '@/components/common/MessageComposer.vue';
import { assistEditorContent, getEditorConversation } from '@/views/creator/_domain/agent.js';

vi.mock('@/views/creator/_domain/agent.js', () => ({
    assistEditorContent: vi.fn(),
    getEditorConversation: vi.fn()
}));

const send = async (wrapper, instruction) => {
    await wrapper.get('textarea').setValue(instruction);
    await wrapper.get('textarea').trigger('keydown', { key: 'Enter' });
    await flushPromises();
};

it('defaults to whole-draft revision and applies only against the unchanged draft', async () => {
    const original = '<h2>原标题</h2><p>当前文章的完整正文</p>';
    getEditorConversation.mockResolvedValue({
        sessionId: 9,
        messages: [{ id: 12, role: 'USER', content: '文章写给后端新人。' }]
    });
    assistEditorContent.mockResolvedValue({ sessionId: 9, reply: '已润色。', result: '## 原标题\n\n润色后的正文。' });
    const setContent = vi.fn(() => ({ run: () => true }));
    const editor = {
        state: { doc: {}, selection: { from: 1, to: 1 } },
        getHTML: vi.fn(() => original),
        chain: () => ({ focus: () => ({ setContent }) })
    };
    const wrapper = mount(EditorAiPanel, { props: { editor, articleId: 84, sessionId: 9 } });
    try {
        await flushPromises();
        expect(getEditorConversation).toHaveBeenCalledWith(84, 9);
        expect(wrapper.text()).toContain('文章写给后端新人。');
        expect(wrapper.findComponent(MessageComposer).exists()).toBe(true);
        expect(wrapper.find('.editor-ai-panel__selection-preview').exists()).toBe(false);
        expect(wrapper.get('.editor-ai-panel__scope').text()).toBe('整篇草稿');
        await send(wrapper, '请润色这篇草稿。');

        expect(assistEditorContent).toHaveBeenLastCalledWith(expect.objectContaining({
            sessionId: 9, articleId: 84, mode: 'EDIT', applyTarget: 'REPLACE_DRAFT',
            content: original, selectedText: '', instruction: '请润色这篇草稿。'
        }));
        expect(assistEditorContent.mock.lastCall[0]).not.toHaveProperty('history');
        expect(setContent).not.toHaveBeenCalled();
        const apply = wrapper.findAll('button').find(button => button.text() === '替换整篇正文');
        editor.getHTML.mockReturnValueOnce('<p>有新改动</p>');
        await apply.trigger('click');
        expect(setContent).not.toHaveBeenCalled();
        expect(wrapper.text()).toContain('草稿已变化');
        await apply.trigger('click');
        expect(setContent).toHaveBeenCalledWith(expect.stringContaining('润色后的正文。'));
    } finally {
        wrapper.unmount();
    }
});

it('automatically uses the selection and applies only a precise-edit tool result', async () => {
    const selectedText = '第一段要改写。\n\n第二段也要改写。';
    const editorListeners = new Map();
    const insertContentAt = vi.fn(() => ({ run: () => true }));
    const deleteRange = vi.fn(() => ({ run: () => true }));
    const editor = {
        state: { doc: { textBetween: () => selectedText }, selection: { from: 3, to: 19 } },
        getText: () => selectedText,
        on: (event, callback) => editorListeners.set(event, callback),
        off: (event) => editorListeners.delete(event),
        chain: () => ({ focus: () => ({ insertContentAt, deleteRange }) })
    };
    assistEditorContent
        .mockResolvedValueOnce({ reply: '这两段在解释不同情况。', result: '' })
        .mockResolvedValueOnce({ reply: '这是改写结果。', result: '改写后的正文。', tool: 'precise_edit_draft' })
        .mockResolvedValueOnce({ reply: '准备删除这段。', result: '', tool: 'precise_edit_draft' });
    const wrapper = mount(EditorAiPanel, { props: { editor } });
    try {
        const preview = wrapper.get('.editor-ai-panel__selection-preview');
        expect(preview.get('p').element.textContent).toBe(selectedText);
        expect(preview.element.nextElementSibling).toBe(wrapper.get('.message-composer').element);
        expect(wrapper.get('.editor-ai-panel__scope').text()).toBe('当前选区');
        await send(wrapper, '这两段是什么意思？');
        expect(assistEditorContent).toHaveBeenLastCalledWith(expect.objectContaining({
            mode: 'EDIT', applyTarget: 'REPLACE_SELECTION', selectedText
        }));
        const applyButtons = () => wrapper.findAll('button').filter(button => button.text() === '应用到选区');
        expect(wrapper.text()).toContain('这两段在解释不同情况。');
        expect(applyButtons()).toHaveLength(0);
        await send(wrapper, '把这两段合并。');
        await applyButtons()[0].trigger('click');
        expect(insertContentAt).toHaveBeenCalledWith({ from: 3, to: 19 }, expect.stringContaining('改写后的正文。'));
        await send(wrapper, '删除这段。');
        await applyButtons()[0].trigger('click');
        expect(deleteRange).toHaveBeenCalledWith({ from: 3, to: 19 });

        editor.state.selection = { from: 19, to: 19 };
        editorListeners.get('selectionUpdate')();
        await wrapper.vm.$nextTick();
        expect(wrapper.find('.editor-ai-panel__selection-preview').exists()).toBe(false);
        expect(wrapper.get('.editor-ai-panel__scope').text()).toBe('整篇草稿');
    } finally {
        wrapper.unmount();
    }
});
