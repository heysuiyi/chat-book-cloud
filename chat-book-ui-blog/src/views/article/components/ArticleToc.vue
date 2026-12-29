<template>
    <nav class="article-toc" aria-label="大纲">
        <div class="toc-header">
            <span class="toc-title">大纲</span>
            <slot />
        </div>
        <div class="toc-scroll-wrapper">
            <div ref="tocContent" class="toc-content">
                <div v-if="!headings.length" class="empty-toc">设置标题后，会在这里显示大纲。</div>
                <ul v-else class="toc-list">
                    <li v-for="heading in headings" :key="heading.pos">
                        <button type="button" class="toc-item" :title="heading.text"
                            :class="[`level-${heading.level}`, { active: activePosition === heading.pos }]"
                            :aria-current="activePosition === heading.pos ? 'location' : undefined"
                            @click="navigate(heading.pos)">
                            {{ heading.text }}
                        </button>
                    </li>
                </ul>
            </div>
        </div>
    </nav>
</template>

<script setup>
import { ref, toRef, watch } from 'vue';
import { useArticleToc } from '../_hooks/useArticleToc.js';

const props = defineProps({ editor: { type: Object, required: true } });
const emit = defineEmits(['navigate']);
const tocContent = ref(null);
const { headings, activePosition, scrollToHeading } = useArticleToc(toRef(props, 'editor'));
defineExpose({ headings, navigate });

function navigate(pos) {
    if (scrollToHeading(pos)) emit('navigate');
}

watch(activePosition, () => {
    const container = tocContent.value;
    const active = container?.querySelector('[aria-current="location"]');
    if (!active) return;

    const item = active.getBoundingClientRect();
    const bounds = container.getBoundingClientRect();
    if (item.top < bounds.top || item.bottom > bounds.bottom) {
        container.scrollTop += item.top - bounds.top - (container.clientHeight - item.height) / 2;
    }
}, { flush: 'post' });
</script>

<style scoped>
.toc-item {
    display: block;
    width: calc(100% - 16px);
    border-block: none;
    border-inline-end: none;
    background: transparent;
    text-align: start;
    font-family: inherit;
}
.toc-item:focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.article-toc .empty-toc { text-align: start; }
</style>
