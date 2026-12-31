// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mount } from '@vue/test-utils';
import { h, nextTick, shallowRef } from 'vue';
import { Editor, EditorContent } from '@tiptap/vue-3';
import StarterKit from '@tiptap/starter-kit';
import ArticleToc from './ArticleToc.vue';
import ArticleViewerToc from './ArticleViewerToc.vue';

const editors = [];
const wrappers = [];

function makeEditor(content) {
    const editor = new Editor({ extensions: [StarterKit], content });
    editors.push(editor);
    return editor;
}

async function withOutline(source) {
    const editor = shallowRef(source);
    const wrapper = mount({
        render() {
            return h('div', [
                h('div', { class: 'scroll-area' }, [h(EditorContent, { editor: editor.value })]),
                h(ArticleToc, { editor: editor.value }, { default: () => h('button', '隐藏') }),
            ]);
        },
    });
    wrappers.push(wrapper);
    await nextTick();
    await nextTick();
    return wrapper;
}

afterEach(() => {
    wrappers.splice(0).forEach(wrapper => wrapper.unmount());
    editors.splice(0).forEach(editor => editor.destroy());
    vi.restoreAllMocks();
});

describe('ArticleViewerToc', () => {
    it('tracks long documents without measuring every heading and detaches on unmount', async () => {
        const target = document.createElement('div');
        target.style.scrollMarginTop = '20px';
        let offset = 0;
        let reads = 0;
        for (let i = 0; i < 1024; i++) {
            const heading = document.createElement('h2');
            heading.id = heading.textContent = 'section-' + i;
            heading.getBoundingClientRect = () => {
                reads++;
                return { top: i * 100 - offset };
            };
            target.append(heading);
        }
        const wrapper = mount(ArticleViewerToc, { props: { contentTarget: target } });
        try {
            for (const [scroll, current] of [[0, 0], [76, 1], [49875, 498], [102400, 1023], [1200, 12]]) {
                reads = 0;
                offset = scroll;
                window.dispatchEvent(new Event('scroll'));
                await nextTick();
                expect(wrapper.get('[aria-current]').text()).toBe('section-' + current);
                expect(reads).toBeLessThanOrEqual(11);
            }
        } finally {
            wrapper.unmount();
        }
        reads = 0;
        window.dispatchEvent(new Event('scroll'));
        expect(reads).toBe(0);
    });

    it('preserves document order for headings inside side-by-side table cells', () => {
        const target = document.createElement('div');
        target.innerHTML = '<table><tr><td><h2 id="a">A</h2><h2 id="b">B</h2></td><td><h2 id="c">C</h2></td></tr></table>';
        target.querySelectorAll('h2').forEach((heading, i) => {
            heading.getBoundingClientRect = () => ({ top: [0, 40, 0][i] });
        });
        const wrapper = mount(ArticleViewerToc, { props: { contentTarget: target } });
        wrappers.push(wrapper);
        expect(wrapper.get('[aria-current]').text()).toBe('C');
    });
});

describe('ArticleToc', () => {
    it('navigates duplicate headings in its own scroll area without changing content or undo history', async () => {
        const content = '<h2>同名</h2><p>正文</p><h3>同名</h3>';
        const other = await withOutline(makeEditor(content));
        const editor = makeEditor(content);
        const dispatch = vi.spyOn(editor.view, 'dispatch');
        const update = vi.fn();
        editor.on('update', update);
        const wrapper = await withOutline(editor);
        const toc = wrapper.getComponent(ArticleToc);
        expect(toc.get('.toc-header button').text()).toBe('隐藏');
        const target = wrapper.get('h3').element;
        vi.spyOn(target, 'getBoundingClientRect').mockReturnValue({ top: 200 });
        const area = wrapper.get('.scroll-area').element;
        vi.spyOn(area, 'getBoundingClientRect').mockReturnValue({ top: 50 });

        await toc.get('button.level-3').trigger('click');
        expect(area.scrollTop).toBe(138);
        expect(other.get('.scroll-area').element.scrollTop).toBe(0);
        expect(toc.emitted('navigate')).toHaveLength(1);
        expect(toc.get('[aria-current="location"]').classes()).toContain('level-3');
        expect(other.get('[aria-current="location"]').classes()).toContain('level-2');
        expect(dispatch).not.toHaveBeenCalled();
        expect(update).not.toHaveBeenCalled();
        expect(editor.getHTML()).toBe(content);
        expect(editor.can().undo()).toBe(false);

        area.scrollTop = 0;
        await wrapper.get('.scroll-area').trigger('scroll');
        expect(toc.get('.active').classes()).toContain('level-2');
        editor.commands.setTextSelection(editor.state.doc.content.size - 1);
        await nextTick();
        expect(toc.get('.active').classes()).toContain('level-3');
    });

    it('tracks silent article loads and detaches from a replaced editor', async () => {
        const initial = makeEditor('<p>正文</p>');
        const source = shallowRef(initial);
        const wrapper = await withOutline(source);
        expect(wrapper.get('.empty-toc').text()).toContain('设置标题');
        initial.commands.setContent('<h2>草稿标题</h2>', { emitUpdate: false });
        await nextTick();
        expect(wrapper.get('.toc-item').text()).toBe('草稿标题');

        const editor = makeEditor('<h3>新文章</h3>');
        source.value = editor;
        await nextTick();
        expect(wrapper.get('.toc-item').text()).toBe('新文章');
        initial.commands.setContent('<h1>旧文章</h1>');
        await nextTick();
        expect(wrapper.get('.toc-item').text()).toBe('新文章');
        const remove = vi.spyOn(wrapper.get('.scroll-area').element, 'removeEventListener');
        editor.destroy();
        await nextTick();
        expect(remove).toHaveBeenCalledWith('scroll', expect.any(Function));
        expect(wrapper.find('.toc-item').exists()).toBe(false);
    });
});
