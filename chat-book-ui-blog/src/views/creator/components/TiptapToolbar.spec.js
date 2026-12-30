// @vitest-environment jsdom
import { expect, it, vi } from 'vitest';
import { nextTick } from 'vue';
import { mount } from '@vue/test-utils';
import TiptapToolbar from './TiptapToolbar.vue';

it('names the formatting buttons and leaves outline navigation outside of the strip', () => {
    const editor = {
        state: { selection: {} },
        isActive: () => false,
        can: () => ({ undo: () => false, redo: () => false }),
    };
    const wrapper = mount(TiptapToolbar, { props: { editor } });
    try {
        expect(wrapper.findAll('button').map(button => button.attributes('aria-label'))).toEqual([
            '撤销', '重做', '清除格式', '段落样式，当前为段落', '加粗', '斜体', '下划线', '删除线',
            '字体颜色', '背景高亮', '对齐方式', '无序列表', '有序列表', '任务列表', '引用', '代码块',
            '分割线', '插入图片', '开启拼写检查'
        ]);
        for (const button of wrapper.findAll('button.toolbar-btn')) {
            expect(button.attributes('aria-label')).toBeTruthy();
            expect(button.attributes('type')).toBe('button');
        }
        expect(wrapper.find('[aria-label$="大纲"]').exists()).toBe(false);
    } finally {
        wrapper.unmount();
    }
});

it('pages by whole buttons, drops the arrows when there is room and preserves every action', async () => {
    let resize;
    const disconnect = vi.fn();
    vi.stubGlobal('ResizeObserver', class {
        constructor(callback) { resize = callback; }
        observe() {}
        disconnect() { disconnect(); }
    });
    const editor = { state: { selection: {} }, isActive: () => false, can: () => ({ undo: () => true, redo: () => true }) };
    const wrapper = mount(TiptapToolbar, { props: { editor } });
    try {
        await nextTick();
        const strip = wrapper.get('.tiptap-toolbar').element;
        Object.defineProperty(wrapper.element, 'clientWidth', { value: 390, configurable: true });
        Object.defineProperty(strip, 'clientWidth', { value: 326 });
        Object.defineProperty(strip, 'scrollWidth', { value: 690 });
        Object.defineProperty(strip.querySelector('button'), 'offsetHeight', { value: 32 });
        strip.scrollBy = vi.fn();
        resize();
        await nextTick();
        await nextTick();
        expect(strip.style.getPropertyValue('--visible-actions')).toBe('9');
        expect(wrapper.get('.previous').element.disabled).toBe(true);
        await wrapper.get('.next').trigger('click');
        expect(strip.scrollBy).toHaveBeenCalledWith(expect.objectContaining({ left: 326 }));
        Object.defineProperty(wrapper.element, 'clientWidth', { value: 860 });
        resize();
        await nextTick();
        expect(wrapper.findAll('.scroll-action')).toHaveLength(0);
        expect(wrapper.findAll('.toolbar-btn')).toHaveLength(19);
        await wrapper.get('[aria-label="开启拼写检查"]').trigger('click');
        expect(wrapper.emitted('toggle-spellcheck')).toHaveLength(1);
    } finally {
        wrapper.unmount();
        vi.unstubAllGlobals();
    }
    expect(disconnect).toHaveBeenCalled();
});
