import { onMounted, onUnmounted, ref, watch } from 'vue';

export function useArticleViewerToc(articleHtmlRef, contentTargetRef) {
    const headings = ref([]);
    const activeId = ref('');
    let sections = [];

    const updateActiveHeading = () => {
        const target = contentTargetRef.value;
        const headingOffset = target ? parseFloat(getComputedStyle(target).scrollMarginTop) || 0 : 0;
        const visibleSection = sections.findLast((section) => section.getBoundingClientRect().top <= headingOffset + 4);
        activeId.value = visibleSection?.id ?? sections[0]?.id ?? '';
    };

    const scrollToHeading = (id) => {
        const section = sections.find((item) => item.id === id);
        section?.scrollIntoView({ block: 'start' });
    };

    watch([articleHtmlRef, contentTargetRef], () => {
        sections = Array.from(contentTargetRef.value?.querySelectorAll('h1[id], h2[id], h3[id], h4[id], h5[id], h6[id]') || []);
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
