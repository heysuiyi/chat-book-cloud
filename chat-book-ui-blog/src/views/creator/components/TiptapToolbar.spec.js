// @vitest-environment jsdom
import { expect, it } from 'vitest';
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
