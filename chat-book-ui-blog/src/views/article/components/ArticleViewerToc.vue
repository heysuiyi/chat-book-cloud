<template>
    <nav class="viewer-toc" aria-label="文章目录">
        <h2 v-if="showTitle" class="toc-title">目录</h2>
        <div ref="tocContent" class="toc-content">
            <div v-if="headings.length === 0" class="empty-toc">暂无目录</div>
            <ul v-else class="toc-list">
                <li v-for="heading in headings" :key="heading.id">
                    <button type="button" class="toc-item" :class="`level-${heading.level}`"
                        :aria-current="activeId === heading.id ? 'location' : undefined"
                        @click="selectHeading(heading.id)">
                        {{ heading.text }}
                    </button>
                </li>
            </ul>
        </div>
    </nav>
</template>

<script setup>
import { ref, toRef, watch } from 'vue';
import { useArticleViewerToc } from '../_hooks/useArticleViewerToc.js';

const props = defineProps({
    articleHtml: { type: String, default: '' },
    contentTarget: { type: Object, default: null },
    showTitle: { type: Boolean, default: true }
});
const emit = defineEmits(['select']);
const tocContent = ref(null);

const { headings, activeId, scrollToHeading } = useArticleViewerToc(
    toRef(props, 'articleHtml'), toRef(props, 'contentTarget')
);

const selectHeading = (id) => {
    scrollToHeading(id);
    emit('select');
};

watch(activeId, () => {
    const container = tocContent.value;
    const active = container?.querySelector('[aria-current="location"]');
    if (!active) return;

    const itemBounds = active.getBoundingClientRect();
    const containerBounds = container.getBoundingClientRect();
    if (itemBounds.top < containerBounds.top || itemBounds.bottom > containerBounds.bottom) {
        container.scrollTop += itemBounds.top - containerBounds.top - (container.clientHeight - itemBounds.height) / 2;
    }
}, { flush: 'post' });
</script>
