import { onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import { currentHeading } from './toc.js';

export function useArticleViewerToc(articleHtmlRef, contentTargetRef) {
    const headings = shallowRef([]);
    const activeId = ref('');
    let sections = [];
    let hasTableHeadings = false;

    const updateActiveHeading = () => {
        const target = contentTargetRef.value;
        const headingOffset = target ? parseFloat(getComputedStyle(target).scrollMarginTop) || 0 : 0;
        const reached = section => section.getBoundingClientRect().top <= headingOffset + 4;
        // 同一行中不同表格单元格内的标题不一定按纵坐标递增。
        const visibleSection = hasTableHeadings ? sections.findLast(reached) : currentHeading(sections, reached);
        activeId.value = visibleSection?.id ?? sections[0]?.id ?? '';
    };

    const scrollToHeading = (id) => {
        const section = sections.find((item) => item.id === id);
        section?.scrollIntoView({ block: 'start' });
    };

    watch([articleHtmlRef, contentTargetRef], () => {
        sections = Array.from(contentTargetRef.value?.querySelectorAll('h1[id], h2[id], h3[id], h4[id], h5[id], h6[id]') || []);
        hasTableHeadings = Boolean(contentTargetRef.value?.querySelector('table :is(h1,h2,h3,h4,h5,h6)[id]'));
        headings.value = sections.map((section, index) => ({
            id: section.id,
            text: section.textContent.trim() || `章节 ${index + 1}`,
            level: Number(section.tagName.slice(1))
        }));
        updateActiveHeading();
    }, { immediate: true, flush: 'post' });

    onMounted(() => {
        window.addEventListener('scroll', updateActiveHeading, { passive: true });
        window.addEventListener('resize', updateActiveHeading);
    });

    onUnmounted(() => {
        window.removeEventListener('scroll', updateActiveHeading);
        window.removeEventListener('resize', updateActiveHeading);
    });

    return { headings, activeId, scrollToHeading };
}
