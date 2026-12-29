<template>
    <div v-if="tab === 'new'" class="canvas-start" id="canvas-page-new" role="tabpanel" aria-labelledby="canvas-tab-new">
        <div class="tab-choices">
            <h2>打开</h2>
            <button type="button" aria-label="打开大纲" @click="emit('open', 'outline')">
                <ListTree aria-hidden="true" />大纲
                <small>{{ headings.length ? headings.length + ' 个章节' : plan ? planLabel : '暂无章节' }}</small>
            </button>
            <button type="button" aria-label="打开文章" @click="emit('open', 'article')">
                <FileText aria-hidden="true" />文章
                <small>{{ generating ? '正在生成' : loading ? '正在读取' : error ? '读取失败' : wordCount ? wordCount + ' 字' : '空白文章' }}</small>
            </button>
        </div>
    </div>
    <div v-else-if="tab === 'outline'" class="outline-page document-view custom-scrollbar"
        id="canvas-page-outline" role="tabpanel" aria-labelledby="canvas-tab-outline">
        <h2>{{ planOnly ? planLabel : title?.trim() || '未命名文章' }}</h2>
        <RichTextViewer v-if="planOnly" :html="planHtml" variant="article" :theme="articleTheme" />
        <template v-else>
            <button v-for="(item, index) in headings" :key="item.pos" type="button"
                class="chapter" :class="{ nested: item.level > 2 }" :aria-label="'跳转到' + item.text"
                @click="emit('jump', item.pos)">
                <span class="number">{{ String(index + 1).padStart(2, '0') }}</span>
                <span><strong>{{ item.text }}</strong><small v-if="item.excerpt">{{ item.excerpt }}</small></span>
                <ChevronRight aria-hidden="true" />
            </button>
            <div v-if="!headings.length" class="no-headings">
                <p>{{ generating ? '生成完成后可以查看文章章节。' : loading ? '正在读取稿件…' : error || '正文中的标题会显示在这里。' }}</p>
                <button type="button" @click="emit('open', 'article')">打开文章 <ArrowRight aria-hidden="true" /></button>
            </div>
            <details v-if="plan">
                <summary>{{ planLabel }}</summary>
                <RichTextViewer :html="planHtml" variant="article" :theme="articleTheme" />
            </details>
        </template>
    </div>
</template>

<script setup>
import { computed } from 'vue';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import ListTree from '@lucide/vue/dist/esm/icons/list-tree.mjs';
import { ArrowRight, FileText } from '@/components/ui/icons.js';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import { useSiteTheme } from '@/composables/useSiteTheme.js';

const props = defineProps({
    tab: String, plan: Object, title: String, headings: { type: Array, default: () => [] },
    wordCount: Number, generating: Boolean, loading: Boolean, error: String
});
const emit = defineEmits(['open', 'jump']);
const { articleTheme } = useSiteTheme();
const planOnly = computed(() => props.plan && !props.headings.length && !props.wordCount);
const planLabel = computed(() => props.plan?.version ? '写作计划 v' + props.plan.version : '写作计划');
const planHtml = computed(() => buildRichTextHtml(props.plan?.markdown || '', 'markdown'));
</script>

<style scoped>
.canvas-start { display: grid; place-items: center; flex: 1; padding: 20px; overflow-y: auto; }
.tab-choices { width: min(100%, 400px); display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.tab-choices h2 { grid-column: 1 / -1; font-size: 14px; font-weight: 500; color: var(--text-color-secondary); margin: 0; }
button {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 0;
    border: 0;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    font-size: 15px;
    text-align: start;
    cursor: pointer;
}
button:focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.tab-choices button {
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
    padding: 16px;
    background: var(--bg-color-base);
    border-radius: var(--border-radius-large);
    font-weight: 600;
}
button:hover { color: var(--color-primary-active); background: var(--workspace-selection); }
svg { width: 16px; height: 16px; }
.tab-choices svg { color: var(--color-primary); width: 20px; height: 20px; margin-bottom: 10px; }
small, .number, .no-headings p { font-size: 13px; font-weight: 400; color: var(--text-color-secondary); }
.chapter {
    width: 100%;
    padding: 13px 10px;
    gap: 12px;
    line-height: 1.6;
    border-radius: var(--border-radius-base);
}
.chapter.nested { padding-inline-start: 30px; }
.number { align-self: flex-start; font-variant-numeric: tabular-nums; line-height: 24px; }
.chapter span:nth-child(2) { min-width: 0; flex: 1; }
.chapter small { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; margin-top: 4px; }
.chapter svg { color: var(--text-color-secondary); }
.no-headings button, summary { color: var(--color-primary-active); font-size: 14px; padding-block: 8px; cursor: pointer; }
details { margin-top: 16px; border-top: 1px solid var(--border-color-base); padding-top: 8px; }
</style>
