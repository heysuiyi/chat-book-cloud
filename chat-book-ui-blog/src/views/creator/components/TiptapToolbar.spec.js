// @vitest-environment jsdom
import { expect, it, vi } from 'vitest';
import { mount } from '@vue/test-utils';
import TiptapToolbar from './TiptapToolbar.vue';

vi.mock('@/views/article/_domain/article.js', () => ({ uploadFile: vi.fn() }));

it('names the formatting buttons and leaves outline navigation outside of the strip', () => {
    const editor = {
        state: { selection: {} },
        isActive: () => false,
        can: () => ({ undo: () => false, redo: () => false }),
    };
    const wrapper = mount(TiptapToolbar, { props: { editor } });
    try {
        for (const button of wrapper.findAll('button.toolbar-btn')) {
            expect(button.attributes('aria-label')).toBeTruthy();
            expect(button.attributes('type')).toBe('button');
        }
        expect(wrapper.find('[aria-label$="大纲"]').exists()).toBe(false);
    } finally {
        wrapper.unmount();
    }
});
