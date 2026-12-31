// @vitest-environment jsdom
import { mount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';

import StreamingMessageRenderer from './StreamingMessageRenderer.vue';

describe('StreamingMessageRenderer', () => {
    it('highlights common aliases and additional languages while preserving the source', async () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: { content: '```js\nconst n = 1;\n```\n\n```haskell\nmodule Main where\n```', streaming: true }
        });
        await vi.waitFor(() => expect(wrapper.findAll('pre code .hljs-keyword').length).toBeGreaterThan(1));
        const token = wrapper.get('code .hljs-keyword').element;
        await wrapper.setProps({ content: wrapper.props('content') + '\n\n新段落' });
        expect(wrapper.get('code .hljs-keyword').element).toBe(token);
        expect(wrapper.get('code').element.textContent).toBe('const n = 1;\n');
    });

    it('keeps plain code readable when the language is unknown or the message changes', async () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: { content: '```unknownlang\n<plain>\n```' }
        });
        expect(wrapper.get('code').text()).toBe('<plain>');
        await wrapper.setProps({ content: '已替换' });
        await vi.dynamicImportSettled();
        expect(wrapper.text()).toBe('已替换');
    });

    it('sanitizes raw html while rendering streaming markdown', () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: {
                content: '第一行\n<script>alert(1)</script>\n第二行',
                streaming: true
            }
        });

        expect(wrapper.text()).toContain('第一行');
        expect(wrapper.text()).toContain('第二行');
        expect(wrapper.find('script').exists()).toBe(false);
    });

    it('renders markdown directly during streaming', () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: {
                content: '这是 **强调** 和 `inline` 示例\n\n- 第一项\n- 第二项\n\n```js\nconst a = 1;\n```',
                streaming: true
            }
        });

        expect(wrapper.find('strong').text()).toContain('强调');
        expect(wrapper.find('code').text()).toContain('inline');
        expect(wrapper.findAll('li')).toHaveLength(2);
        expect(wrapper.find('pre').text()).toContain('const a = 1;');
    });

    it('degrades unfinished code fences into stable plain code blocks', () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: {
                content: '```js\nconst a = 1;',
                streaming: true
            }
        });

        expect(wrapper.find('pre').exists()).toBe(true);
        expect(wrapper.find('pre').classes()).not.toContain('hljs');
        expect(wrapper.text()).toContain('const a = 1;');
    });

    it('preserves earlier DOM and only animates newly appended prose', async () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: { content: '首段 **加粗**\n\n固定', streaming: true }
        });
        const firstParagraph = wrapper.find('p').element;
        const firstInk = wrapper.get('.stream-ink').element;

        await wrapper.setProps({ content: '首段 **加粗**\n\n固定新增' });

        expect(wrapper.find('p').element).toBe(firstParagraph);
        expect(wrapper.get('.stream-ink').element).toBe(firstInk);
        expect(wrapper.findAll('.stream-ink').at(-1).text()).toBe('新增');
        expect(wrapper.text()).toContain('固定新增');
    });

    it('reconciles Markdown and removes animation spans when the final answer arrives', async () => {
        const wrapper = mount(StreamingMessageRenderer, {
            props: { content: '首段\n\n**加', streaming: true }
        });

        await wrapper.setProps({ content: '首段\n\n**加粗**' });
        expect(wrapper.get('strong').text()).toBe('加粗');
        await wrapper.setProps({ content: '首段\n\n**完整**', streaming: false });

        expect(wrapper.get('strong').text()).toBe('完整');
        expect(wrapper.find('.stream-ink').exists()).toBe(false);
    });
});
