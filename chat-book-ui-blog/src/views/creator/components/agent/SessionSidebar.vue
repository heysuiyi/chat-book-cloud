<template>
    <div class="session-sidebar">
        <div class="sidebar-actions">
            <button type="button" class="sidebar-link" @click="newChat">
                <PenLine aria-hidden="true" />新聊天
            </button>
            <UiInput v-model="searchKeyword" class="search-input" size="small" clearable
                aria-label="搜索文章和对话" placeholder="搜索文章和对话"
                @input="scheduleSearch" @clear="search" @keydown.enter.prevent="search">
                <template #prefix><UiIcon aria-hidden="true"><Search /></UiIcon></template>
            </UiInput>
        </div>

        <section v-for="group in groups" :key="group.id" class="history-section" :aria-label="group.title">
            <div class="group-header">
                <h3>
                    <button type="button" class="group-heading" :aria-expanded="!collapsed[group.id]"
                        @click="collapsed[group.id] = !collapsed[group.id]">
                        {{ group.title }}<ChevronRight aria-hidden="true" />
                    </button>
                </h3>
                <button v-if="group.id === 'articles'" type="button" class="workspace-action"
                    aria-label="新建文章" title="新建文章" aria-haspopup="dialog" :disabled="store.creatingSession"
                    @click="emit('create-article')">
                    <Plus aria-hidden="true" />
                </button>
            </div>
            <div v-if="!collapsed[group.id]">
                <div v-for="{ article, threads } in group.scopes" :key="article?.articleId ?? 'chat'" class="history-group">
                    <div v-if="article" class="workspace-row"
                        :class="{ 'is-current': article.articleId === store.workspaceArticleId }">
                        <button type="button" class="folder-toggle" :aria-expanded="expanded.has(article.articleId)"
                            :aria-label="`${expanded.has(article.articleId) ? '收起' : '展开'}工作区 ${article.title || '未命名文章'}`"
                            @click="toggleFolder(article.articleId)">
                            <ChevronRight aria-hidden="true" />
                        </button>
                        <button type="button" class="sidebar-link workspace-link"
                            :aria-current="article.articleId === store.workspaceArticleId ? 'location' : undefined"
                            :title="article.title || '未命名文章'" @click="openWorkspace(article.articleId)">
                            <component :is="expanded.has(article.articleId) ? FolderOpen : Folder" aria-hidden="true" />
                            <span class="row-name">{{ article.title || '未命名文章' }}</span>
                        </button>
                        <button v-if="canRename(article)" type="button" class="workspace-action rename-action"
                            :aria-label="`重命名文章 ${article.title || '未命名文章'}`" title="重命名文章" aria-haspopup="dialog"
                            @click="emit('rename-article', article)">
                            <Pencil aria-hidden="true" />
                        </button>
                    </div>
                    <div v-if="!article || expanded.has(article.articleId)" :class="{ 'workspace-threads': article }">
                        <button v-if="article" type="button" class="sidebar-link new-thread"
                            @click="openWorkspace(article.articleId)">
                            <Plus aria-hidden="true" />新对话
                        </button>
                        <ul v-if="threads.list.length" class="session-list">
                            <li v-for="item in threads.list" :key="item.id" class="session-row"
                                :class="{ 'is-active': item.id === store.sessionId }">
                                <button type="button" class="sidebar-link session-item"
                                    :aria-current="item.id === store.sessionId ? 'page' : undefined"
                                    @click="selectSession(item, article)">
                                    <span class="row-name" :title="item.title">{{ item.title }}</span>
                                    <span v-if="item.id !== store.sessionId && store.isSessionRunning(item.id)"
                                        class="ui-spinner session-spinner" role="img" aria-label="任务进行中"></span>
                                </button>
                                <button type="button" class="delete-session-btn"
                                    :aria-label="`删除会话 ${item.title}`" title="删除会话"
                                    :disabled="store.loadingSession || Boolean(store.deletingSessionId) || store.isSessionRunning(item.id)"
                                    @click="deleteSession(item)">
                                    <Trash aria-hidden="true" />
                                </button>
                            </li>
                        </ul>
                        <p v-if="threads.loading" role="status" class="hint">正在加载…</p>
                        <p v-else-if="!threads.list.length && (searchKeyword.trim() || !article)" class="hint">
                            {{ searchKeyword.trim() ? '没有匹配的对话' : '暂无聊天' }}
                        </p>
                        <UiButton v-if="threads.hasMore && !threads.loading" text class="load-more" :loading="threads.loadingMore"
                            @click="loadMore(article)">{{ article ? '更多对话' : '更多聊天' }}</UiButton>
                    </div>
                </div>
                <template v-if="group.id === 'articles'">
                    <p v-if="store.workspacesLoading" role="status" class="hint">正在加载文章…</p>
                    <p v-else-if="!group.scopes.length" class="hint">
                        {{ searchKeyword.trim() ? '没有匹配的文章' : '暂无文章' }}
                    </p>
                    <UiButton v-else-if="store.hasMoreWorkspaces" text class="load-more"
                        @click="store.loadMoreWorkspaces()">更多文章</UiButton>
                </template>
            </div>
        </section>
    </div>
</template>

<script setup>
import { computed, inject, onBeforeUnmount, reactive, ref, watch } from 'vue';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import FolderOpen from '@lucide/vue/dist/esm/icons/folder-open.mjs';
import { Folder, Pencil, PenLine, Plus, Search, Trash } from '@/components/ui/icons.js';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { confirmAction } from '@/utils/feedback.js';

const emit = defineEmits(['create-article', 'rename-article']);
const store = useAgentStudioStore();
const mobilePanel = inject('workspaceMobilePanel', null);
const searchKeyword = ref('');
const collapsed = reactive({ articles: false, chats: false });
const expanded = reactive(new Set());
let searchTimer;

const articles = computed(() => {
    const { workspaceArticleId: articleId, workspaceArticleTitle: title, workspaceArticles: list = [] } = store;
    if (!articleId || store.sessionHistoryKeyword || store.workspaceContext?.status === 'UNAVAILABLE'
        || list.some(item => item.articleId === articleId)) return list;
    return [{ articleId, title, status: store.workspaceContext?.status }, ...list];
});

function canRename(article) {
    const status = article.articleId === store.workspaceArticleId
        ? store.workspaceContext?.status ?? article.status : article.status;
    return status === 'DRAFT' || status === 'UNPUBLISHED';
}

const groups = computed(() => [
    {
        id: 'articles', title: '文章工作区',
        scopes: articles.value.map(article => ({
            article,
            threads: store.workspaceThreads?.[article.articleId] ?? { list: [] }
        }))
    },
    {
        id: 'chats', title: '聊天',
        scopes: [{ threads: {
            list: store.sessionHistory, loading: store.sessionHistoryLoading,
            hasMore: store.hasMoreSessionHistory, loadingMore: store.sessionHistoryLoadingMore
        } }]
    }
]);

watch(() => store.workspaceArticleId, articleId => {
    if (articleId) {
        collapsed.articles = false;
        expanded.add(articleId);
    }
}, { immediate: true });

watch(() => store.sessionHistoryKeyword, keyword => {
    searchKeyword.value = keyword ?? '';
}, { immediate: true });

function search() {
    window.clearTimeout(searchTimer);
    collapsed.articles = false;
    collapsed.chats = false;
    store.refreshSessionHistory(searchKeyword.value.trim());
}

function scheduleSearch() {
    window.clearTimeout(searchTimer);
    searchTimer = window.setTimeout(search, 260);
}

onBeforeUnmount(() => window.clearTimeout(searchTimer));

function newChat() {
    mobilePanel?.close();
    store.openFreshSession();
}

function openWorkspace(articleId) {
    expanded.add(articleId);
    mobilePanel?.close();
    store.openArticleWorkspace(articleId);
}

function toggleFolder(articleId) {
    if (expanded.delete(articleId)) return;
    expanded.add(articleId);
    const threads = store.workspaceThreads?.[articleId];
    if (!threads || (!threads.loading && threads.number === 0)) store.loadWorkspaceSessions(articleId);
}

function loadMore(article) {
    if (article) store.loadWorkspaceSessions(article.articleId, true);
    else store.loadMoreSessionHistory();
}

function selectSession(item, article) {
    mobilePanel?.close();
    store.openSessionHistory(article ? { ...item, articleId: article.articleId } : item);
}

async function deleteSession(item) {
    try {
        await confirmAction(`确定删除「${item.title}」吗？`, '删除会话', {
            confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning'
        });
        await store.removeSession(item.id);
    } catch (error) {
        if (error === 'cancel' || error === 'close') return;
        console.error('Failed to delete agent session:', error);
    }
}
</script>

<style scoped>
.sidebar-actions, .session-list {
    display: grid;
    gap: 2px;
    margin: 0;
    padding: 0;
    list-style: none;
}
.sidebar-link, .group-heading, .delete-session-btn, .folder-toggle, .workspace-action {
    display: flex;
    align-items: center;
    gap: 9px;
    width: 100%;
    min-width: 0;
    min-height: 35px;
    padding: 0 8px;
    border: 0;
    border-radius: 8px;
    background: transparent;
    color: var(--text-color-regular);
    text-align: start;
    font: inherit;
    font-size: 14px;
    cursor: pointer;
}
.sidebar-actions .sidebar-link {
    min-height: 36px;
    font-weight: 500;
}
.sidebar-link svg, .delete-session-btn svg, .group-heading svg, .workspace-action svg {
    flex: none;
    width: 16px;
    height: 16px;
}
.search-input :deep(.ui-input__wrapper) {
    --control-bg: transparent;
    --control-border: transparent;
    border-radius: 8px;
    padding-inline: 8px;
}
.search-input :deep(.ui-input__wrapper:is(:hover, :focus-within)) { --control-bg: var(--bg-color-white); }
.history-section { margin-block-start: 16px; }
.group-header { display: flex; align-items: center; margin-block-end: 3px; }
.group-header h3 { margin: 0; flex: 1; }
.group-heading {
    min-height: 28px;
    font-size: 12px;
    font-weight: 600;
    color: var(--text-color-secondary);
    gap: 5px;
}
.group-heading:hover { color: var(--text-color-primary); }
.workspace-row {
    display: flex;
    align-items: center;
    border-radius: 8px;
}
.folder-toggle {
    flex: 0 0 24px;
    padding: 0;
    justify-content: center;
    color: var(--text-color-secondary);
}
.folder-toggle:hover { color: var(--text-color-primary); }
.workspace-link { flex: 1; padding-inline-start: 0; gap: 7px; }
.group-heading svg, .folder-toggle svg { width: 13px; height: 13px; }
.group-heading[aria-expanded="true"] svg, .folder-toggle[aria-expanded="true"] svg { transform: rotate(90deg); }
.session-spinner { flex: none; font-size: 12px; margin-inline-start: auto; }
.workspace-threads {
    margin: 2px 0 5px 31px;
    padding-inline-start: 7px;
    border-inline-start: 1px solid var(--border-color-base);
}
.workspace-threads .sidebar-link { font-size: 13px; min-height: 32px; }
.new-thread { color: var(--text-color-secondary); gap: 5px; }
.new-thread svg { width: 14px; height: 14px; }
.session-row {
    display: flex;
    align-items: center;
    min-width: 0;
    padding-inline-end: 3px;
    border-radius: 8px;
}
.sidebar-actions .sidebar-link:hover, .workspace-row:hover, .new-thread:hover,
.session-row:is(:hover, :focus-within) {
    background: var(--workspace-hover);
}
.session-row.is-active, .workspace-row.is-current {
    background: var(--workspace-selection);
    color: var(--text-color-primary);
    font-weight: 500;
}
.session-row.is-active .session-item, .workspace-row.is-current .workspace-link { color: inherit; }
.session-item { flex: 1; }
.row-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sidebar-link:focus-visible, .group-heading:focus-visible, .delete-session-btn:focus-visible,
.folder-toggle:focus-visible, .workspace-action:focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: -2px;
}
.delete-session-btn, .workspace-action {
    flex: 0 0 28px;
    min-height: 28px;
    justify-content: center;
    padding: 0;
    opacity: 0;
    pointer-events: none;
    color: var(--text-color-secondary);
}
.session-row:is(:hover, :focus-within) .delete-session-btn,
:is(.group-header, .workspace-row):is(:hover, :focus-within) .workspace-action { opacity: 1; pointer-events: auto; }
.workspace-action { margin-inline-end: 3px; }
.workspace-action:hover { background: var(--workspace-selection); color: var(--text-color-primary); }
.workspace-action:disabled { cursor: not-allowed; }
.rename-action svg { width: 14px; height: 14px; }
.delete-session-btn:hover:not(:disabled) {
    background: color-mix(in srgb, var(--color-danger) 12%, transparent);
    color: var(--color-danger);
}
.session-row:is(:hover, :focus-within) .delete-session-btn:disabled {
    opacity: 0.4;
    cursor: not-allowed;
}
.hint, .load-more {
    margin: 0;
    padding: 6px 8px;
    color: var(--text-color-secondary);
    font-size: 13px;
}
.load-more:hover { color: var(--color-primary); }
@media (hover: none), (pointer: coarse) {
    .folder-toggle { flex-basis: 36px; min-height: 40px; }
    .workspace-threads { margin-inline-start: 43px; }
    .delete-session-btn, .workspace-action { flex-basis: 38px; min-height: 38px; opacity: 1; pointer-events: auto; }
    .delete-session-btn:disabled { opacity: 0.4; }
    .sidebar-link, .workspace-threads .sidebar-link, .group-heading { min-height: 40px; }
}
</style>
