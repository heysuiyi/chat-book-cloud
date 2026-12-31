import { nextTick, onMounted, ref, shallowRef, watch } from 'vue';
import { currentHeading } from './toc.js';

export function useArticleToc(editorRef) {
    const headings = shallowRef([]);
    const activePosition = ref(null);
    let scrollArea;
    let jumpOffset;

    function scrollToHeading(pos) {
        const editor = editorRef.value;
        if (!editor || editor.isDestroyed) return false;
        const element = editor.view.nodeDOM(pos);
        if (!element) return false;

        activePosition.value = pos;
        if (scrollArea) {
            scrollArea.scrollTop += element.getBoundingClientRect().top - scrollArea.getBoundingClientRect().top - 12;
            // Near the end of the article the browser may clamp the requested offset.
            jumpOffset = scrollArea.scrollTop;
        } else {
            element.scrollIntoView?.({ block: 'start' });
        }
        return true;
    }

    function bindEditor(editor, _, onCleanup) {
        headings.value = [];
        activePosition.value = null;
        if (!editor || editor.isDestroyed) return;

        function followSelection() {
            const cursor = editor.state.selection.from;
            activePosition.value = currentHeading(headings.value, item => item.pos <= cursor)?.pos ?? null;
        }

        function readHeadings() {
            // Positions identify even duplicate headings without writing IDs into the document.
            const items = [];
            editor.state.doc.descendants((node, pos, parent, index) => {
                if (node.type.name === 'heading') {
                    const next = parent.maybeChild(index + 1);
                    items.push({
                        pos, text: node.textContent.trim() || '未命名标题', level: node.attrs.level,
                        excerpt: next && next.type.name !== 'heading' ? next.textContent.trim().slice(0, 160) : ''
                    });
                }
                return !node.isTextblock;
            });
            headings.value = items;
            followSelection();
        }

        function onTransaction({ transaction, appendedTransactions }) {
            if (transaction.docChanged || appendedTransactions?.some(tr => tr.docChanged)) readHeadings();
        }

        function followScroll() {
            if (editor.isDestroyed || !headings.value.length || scrollArea.scrollTop === jumpOffset) return;
            jumpOffset = undefined;
            if (scrollArea.scrollTop > 0 && scrollArea.scrollTop + scrollArea.clientHeight >= scrollArea.scrollHeight - 1) {
                activePosition.value = headings.value.at(-1).pos;
                return;
            }
            const top = scrollArea.getBoundingClientRect().top + 24;
            let current = headings.value[0];
            for (const item of headings.value) {
                const element = editor.view.nodeDOM(item.pos);
                if (element && element.getBoundingClientRect().top > top) break;
                current = item;
            }
            activePosition.value = current.pos;
        }

        let detached = false;
        function detach() {
            if (detached) return;
            detached = true;
            editor.off('transaction', onTransaction);
            editor.off('selectionUpdate', followSelection);
            editor.off('destroy', detach);
            scrollArea?.removeEventListener('scroll', followScroll);
            scrollArea = null;
            jumpOffset = undefined;
            headings.value = [];
            activePosition.value = null;
        }

        readHeadings();
        editor.on('transaction', onTransaction);
        editor.on('selectionUpdate', followSelection);
        editor.on('destroy', detach);
        onCleanup(detach);

        // EditorContent moves the editor into its scroll area after mounting.
        nextTick(() => {
            if (detached || editor.isDestroyed) return;
            scrollArea = editor.view.dom.closest('.scroll-area');
            scrollArea?.addEventListener('scroll', followScroll, { passive: true });
            if (scrollArea?.scrollTop) followScroll();
        });
    }

    onMounted(() => watch(editorRef, bindEditor, { immediate: true }));

    return { headings, activePosition, scrollToHeading };
}
