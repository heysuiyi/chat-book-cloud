<template>
    <UiOverlay :model-value="true" :title="workspace ? workspace.title + ' · 文章' : '我的文章'" width="560px"
        class="studio-articles" :dismissible="!linking" @update:model-value="emit('close')">
        <div class="article-filters">
            <template v-if="workspace">
                <button type="button" :aria-pressed="linkedOnly" @click="linkedOnly = true">工作区文章</button>
                <button type="button" :aria-pressed="!linkedOnly" @click="linkedOnly = false">我的文章</button>
            </template>
            <UiButton text :disabled="!!linking" @click="emit('create')"><Plus aria-hidden="true" />新建文章</UiButton>
        </div>
        <UiInput v-model="keyword" aria-label="搜索文章" placeholder="搜索文章标题" clearable />
        <div class="article-results" :aria-busy="loading">
            <div v-for="item in rows" :key="item.articleId" class="article-row">
                <button class="open" type="button" :title="item.title || '未命名文章'" :disabled="!!linking"
                    @click="emit('open', item.articleId)">
                    <FileText aria-hidden="true" /><span>{{ item.title || '未命名文章' }}</span>
                </button>
                <button v-if="['DRAFT', 'UNPUBLISHED'].includes(item.status)" type="button" title="重命名文章"
                    :aria-label="'重命名文章 ' + item.title" :disabled="!!linking" @click="emit('rename', item)">
                    <Pencil aria-hidden="true" />
                </button>
                <button type="button" title="围绕文章新建对话" :aria-label="'新对话 ' + (item.title || '未命名文章')"
                    :disabled="!!linking" @click="emit('chat', item.articleId)"><SquarePen aria-hidden="true" /></button>
                <button v-if="workspace" type="button" :disabled="!!linking" class="link"
                    :aria-label="(item.linked ? '从工作区移除 ' : '添加到工作区 ') + (item.title || '未命名文章')"
                    @click="toggleLink(item)">{{ item.linked ? '移除' : '添加' }}</button>
            </div>
            <p v-if="error" role="alert">{{ error }}</p>
            <p v-else-if="loading" role="status">正在读取文章…</p>
            <div v-else-if="!rows.length" class="empty">
                <span v-if="keyword.trim()">没有匹配的文章</span>
                <template v-else-if="linkedOnly">
                    <p>这个工作区还没有文章</p>
                    <UiButton text @click="linkedOnly = false">从我的文章中添加</UiButton>
                </template>
                <span v-else>暂无文章</span>
            </div>
            <UiButton v-else-if="rows.length < total" text @click="load(true)">更多文章</UiButton>
        </div>
    </UiOverlay>
</template>

<script setup>
import { onBeforeUnmount, ref, watch } from 'vue';
import SquarePen from '@lucide/vue/dist/esm/icons/square-pen.mjs';
import { FileText, Pencil, Plus } from '@/components/ui/icons.js';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { getStudioArticles, setWorkspaceArticle } from '../../_domain/agent.js';

const props = defineProps({ workspace: Object });
const emit = defineEmits(['close', 'open', 'chat', 'create', 'rename']);
const linkedOnly = ref(!!props.workspace);
const keyword = ref('');
const rows = ref([]);
const total = ref(0);
const loading = ref(false);
const linking = ref(null);
const error = ref('');
let page = 0;
let serial = 0;
let timer;

async function load(append = false) {
    clearTimeout(timer);
    const token = ++serial;
    const pageNo = append ? page + 1 : 1;
    loading.value = true;
    error.value = '';
    if (!append) rows.value = [];
    try {
        const data = await getStudioArticles({ workspaceId: props.workspace?.id, linkedOnly: linkedOnly.value,
            keyword: keyword.value.trim(), pageNo });
        if (token !== serial) return;
        const linkedIds = new Set(data.linkedIds);
        const batch = data.list.map(row => ({ ...row, linked: linkedIds.has(row.articleId) }));
        rows.value = append ? [...rows.value, ...batch] : batch;
        total.value = data.total;
        page = pageNo;
    } catch {
        if (token === serial) error.value = '读取文章失败，请稍后再试。';
    } finally {
        if (token === serial) loading.value = false;
    }
}

async function toggleLink(item) {
    if (linking.value) return;
    linking.value = item.articleId;
    error.value = '';
    try {
        await setWorkspaceArticle(props.workspace.id, item.articleId, !item.linked);
        item.linked = !item.linked;
        if (linkedOnly.value || !rows.value.includes(item)) await load();
    } catch {
        error.value = '未能更新文章关联，请重试。';
    } finally {
        linking.value = null;
    }
}

watch(linkedOnly, () => load(), { immediate: true });
watch(keyword, () => {
    serial++;
    clearTimeout(timer);
    loading.value = true;
    timer = setTimeout(load, 220);
});
onBeforeUnmount(() => { serial++; clearTimeout(timer); });
</script>

<style scoped>
.article-filters, .article-row, .article-row button { display: flex; align-items: center; gap: 6px; }
.article-filters { margin-block-end: 12px; flex-wrap: wrap; }
.article-filters button { white-space: nowrap; }
.article-filters > :last-child { margin-inline-start: auto; }
.article-filters > button, .article-row button {
    border: 0; background: transparent; color: var(--text-color-regular); font: inherit;
    border-radius: 8px; padding: 8px; cursor: pointer; font-size: 14px;
}
.article-filters [aria-pressed="true"], .article-row:hover, .article-row:focus-within { background: var(--bg-color-base); }
.article-row button:hover, .article-filters button:hover, .article-row .link { color: var(--color-primary); }
.article-results { overflow-y: auto; margin-block-start: 12px; max-height: min(400px, 50dvh); }
.article-row { min-height: 42px; border-radius: 8px; }
.article-row button:not(.open) { flex: none; }
.article-row .open { min-width: 0; flex: 1; gap: 10px; }
.open span { text-overflow: ellipsis; overflow: hidden; white-space: nowrap; }
svg { width: 16px; height: 16px; flex: none; }
.empty, [role="status"] { padding: 24px 0; text-align: center; color: var(--text-color-secondary); }
[role="alert"] { color: var(--color-danger); }
@media (max-width: 360px) {
    .article-filters, .article-row { gap: 2px; }
    .article-filters > button { font-size: 13px; padding-inline: 5px; gap: 2px; }
    .article-row button { padding-inline: 6px; }
}
</style>
