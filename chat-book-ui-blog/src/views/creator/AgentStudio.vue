<template>
    <div class="workspace-layout" :class="{ 'is-split': panel.visible, 'is-full': full }"
        @keydown.esc="exitFullView" @keydown.s="saveShortcut">
        <Teleport v-if="sidebarReady" to="#workspace-agent-sessions">
            <SessionSidebar @create-space="nameWorkspace()" @rename-space="nameWorkspace" @new-thread="startThread"
                @choose-article="choosingArticle = true" />
        </Teleport>
        <StudioArticles v-if="choosingArticle" :workspace="store.activeWorkspace" @close="choosingArticle = false"
            @create="nameArticle()" @rename="nameArticle" @open="openArticle"
            @chat="id => startThread(store.activeWorkspaceId, id)" />
        <WorkspaceTitleDialog v-if="naming" :initial-title="naming.title" :space="naming.space"
            :renaming="!!(naming.workspaceId || naming.articleId)" :submit="saveTitle"
            @remove="removeWorkspace" @close="naming = null" />
        <ChatController ref="chat" class="studio-chat" :read-only-article="canvas?.published || !!canvas?.loadError"
            :publication="canvas?.publication" @edit-publication="editPublication" @append="appendReply">
            <template #actions>
                <button v-if="!panel.visible" ref="opener" class="workspace-toggle" type="button"
                    aria-label="展开写作画布" title="展开写作画布" aria-controls="writing-workspace"
                    aria-expanded="false" :disabled="store.loadingSession" @click="expand">
                    <PanelRight aria-hidden="true" />
                </button>
            </template>
        </ChatController>

        <aside v-show="panel.visible" id="writing-workspace" aria-label="写作画布" class="writing-workspace">
            <CanvasTabs ref="tabs" :tabs="panel.tabs" :active="panel.tab"
                @add="openTab('new')" @select="selectTab" @close="closeTab">
                <button type="button" :aria-label="fullLabel" :title="fullLabel" :aria-pressed="full"
                    @click="full = !full">
                    <component :is="full ? Minimize : Maximize" aria-hidden="true" />
                </button>
                <button type="button" aria-label="隐藏写作画布" title="隐藏写作画布"
                    aria-expanded="true" aria-controls="writing-workspace" @click="hide">
                    <PanelRight aria-hidden="true" />
                </button>
            </CanvasTabs>
            <CanvasNavigator v-if="panel.tab !== 'article'" :tab="panel.tab" :plan="planDocument"
                :headings="canvas?.toc?.headings" :title="canvas?.title" :word-count="canvas?.wordCount"
                :loading="!!panel.article && (!canvas || canvas.loading)" :error="canvas?.loadError"
                :generating="store.generatingDraft" @open="openTab" @jump="jumpToChapter" />
            <div v-show="panel.tab === 'article'" class="article-page" id="canvas-page-article"
                role="tabpanel" aria-labelledby="canvas-tab-article">
                <div v-if="!store.generatingDraft && !store.targetArticleId && panel.article?.saved && !panel.article.moderationId && !panel.pending"
                    class="workspace-notice">
                    <span>这篇文章已独立保存</span>
                    <button type="button" :disabled="store.creatingSession || store.loadingSession || panel.article.saving || panel.article.dirty || store.isSessionRunning(store.sessionId)"
                        @click="store.useCanvasArticle">在当前对话中使用</button>
                </div>
                <div v-if="store.generatingDraft" class="document-view">
                    <div class="generating">
                        <span role="status">{{ store.draftStreamingStatusText || '正在生成文章草稿…' }}</span>
                        <button type="button" :disabled="store.interruptingDraft" @click="store.interruptDraft">停止生成</button>
                    </div>
                    <h2 v-if="preview?.title">{{ preview.title }}</h2>
                    <p v-if="preview?.summary">{{ preview.summary }}</p>
                    <RichTextViewer v-if="preview?.content" :html="previewHtml" variant="article" :theme="articleTheme" />
                    <UiSkeleton v-else :rows="6" animated />
                </div>
                <div v-else-if="!panel.article && panel.tab === 'article'" class="document-view">
                    <p role="status">{{ store.draftStreamingStatusText || '没有生成正文' }}</p>
                    <button type="button" @click="openTab('article')">开始写作</button>
                </div>
                <div v-else-if="panel.pending" class="workspace-notice">
                    <span>有新稿件可打开，当前编辑已保留。</span>
                    <button type="button" @click="switchArticle">打开新稿件</button>
                    <button type="button" @click="panel.pending = null">保留当前稿件</button>
                </div>
                <DraftCanvas v-if="panel.article" v-show="!store.generatingDraft"
                    :key="panel.article.key" ref="canvas" :article="panel.article" />
            </div>
        </aside>
    </div>
</template>

<script setup>
import { computed, defineAsyncComponent, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router';
import Maximize from '@lucide/vue/dist/esm/icons/maximize.mjs';
import Minimize from '@lucide/vue/dist/esm/icons/minimize.mjs';
import PanelRight from '@lucide/vue/dist/esm/icons/panel-right.mjs';
import { UiSkeleton } from '@/components/ui/primitives.js';
import { useAgentModelsStore } from '@/store/agentModels.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { useSiteTheme } from '@/composables/useSiteTheme.js';
import { getWritingPlanMarkdown } from './_domain/agent.js';
import { confirmAction, notify } from '@/utils/feedback.js';
import StudioArticles from './components/agent/StudioArticles.vue';
import SessionSidebar from './components/agent/SessionSidebar.vue';
import WorkspaceTitleDialog from './components/agent/WorkspaceTitleDialog.vue';
import ChatController from './components/agent/ChatController.vue';
import CanvasTabs from './components/agent/CanvasTabs.vue';
import CanvasNavigator from './components/agent/CanvasNavigator.vue';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';

const DraftCanvas = defineAsyncComponent(() => import('./components/agent/DraftCanvas.vue'));
const route = useRoute();
const router = useRouter();
const store = useAgentStudioStore();
const modelPreferences = useAgentModelsStore();
const { articleTheme } = useSiteTheme();
const panel = computed(() => store.workspace);
const full = inject('fullWorkspace', ref(false));
const canvasVisible = inject('agentCanvasVisible', ref(false));
const studioReturn = inject('studioReturn', ref(null));
const singlePane = window.matchMedia?.('(max-width: 699px)');
const fullLabel = computed(() => full.value ? '退出完整视图' : '进入完整视图');
const chat = ref(null);
const canvas = ref(null);
const mobilePanel = inject('workspaceMobilePanel', null);
const sidebarReady = ref(false);
const naming = ref(null);
const choosingArticle = ref(false);
const opener = ref(null);
const tabs = ref(null);
const planDocument = computed(() => {
    const { plan, planVersion } = store.writingNotebook ?? {};
    const opened = store.openPlanDocument;
    if (opened && !(planVersion > opened.version)) return opened;
    const markdown = getWritingPlanMarkdown(plan);
    return markdown ? { markdown, version: planVersion } : opened;
});
const preview = computed(() => store.streamingDraftPreview);
const previewHtml = computed(() => buildRichTextHtml(preview.value?.content || '', 'markdown'));

async function startThread(workspaceId, articleId = null) {
    choosingArticle.value = false;
    await store.openWorkspace(workspaceId, articleId);
    if (store.sessionId || store.activeWorkspaceId !== workspaceId || store.targetArticleId !== articleId) return;
    panel.value.visible = false;
    chat.value?.focusComposer();
}

function openArticle(id) {
    choosingArticle.value = false;
    return store.openWorkspace(store.activeWorkspaceId, id);
}

function nameWorkspace(space = {}) {
    naming.value = { space: true, workspaceId: space.id, title: space.title ?? '' };
}

async function removeWorkspace() {
    const { workspaceId, title } = naming.value;
    naming.value = null;
    try {
        await confirmAction(`删除「${title}」后，对话会回到最近对话，文章仍在我的文章中。`, '删除工作区', {
            confirmButtonText: '删除工作区', cancelButtonText: '取消', type: 'warning'
        });
        await store.deleteWorkspace(workspaceId);
    } catch (error) {
        if (error !== 'cancel' && error !== 'close') notify.error('删除工作区失败，请稍后重试');
    }
}

function nameArticle(article = {}) {
    choosingArticle.value = false;
    const current = article.articleId && article.articleId === panel.value.article?.articleId;
    naming.value = {
        articleId: article.articleId,
        title: (current ? canvas.value?.title : null) ?? article.title ?? ''
    };
}

async function saveTitle(title) {
    const { space, workspaceId, articleId, title: originalTitle } = naming.value;
    if (space) {
        const id = await store.saveWorkspace(title, workspaceId);
        if (id && !workspaceId) {
            mobilePanel?.close();
            void startThread(id);
        }
    } else if (!articleId) {
        const id = await store.createArticle(title);
        void openArticle(id);
    } else if (articleId === panel.value.article?.articleId) {
        if (!canvas.value) throw new Error('正在加载文章，请稍后重试');
        await canvas.value.renameTitle(title);
    } else {
        await store.renameStudioArticle(articleId, originalTitle, title);
    }
}

async function focusTab() {
    await nextTick();
    if (panel.value.visible) tabs.value?.focus();
    else opener.value?.focus({ preventScroll: true });
}

function selectTab(key) {
    panel.value.tab = key;
    return focusTab();
}

function openTab(key) {
    store.openWritingWorkspace(key);
    return focusTab();
}

function closeTab(key) {
    store.closeWorkspaceTab(key);
    return focusTab();
}

async function jumpToChapter(position) {
    const current = canvas.value;
    await openTab('article');
    if (current === canvas.value) current?.toc?.navigate(position);
}

function expand() {
    panel.value.visible = true;
    return focusTab();
}

function hide() {
    full.value = false;
    panel.value.visible = false;
    return focusTab();
}

function exitFullView(event) {
    if (full.value && !event.defaultPrevented && !event.target.closest('dialog')) full.value = false;
}

function saveShortcut(event) {
    if (!(event.ctrlKey || event.metaKey) || event.altKey || event.shiftKey || event.isComposing
        || event.defaultPrevented || event.target.closest('dialog, [role="dialog"]')) return;
    if (!panel.value.visible || panel.value.tab !== 'article' || store.generatingDraft
        || store.loadingSession || !canvas.value?.canSave) return;
    event.preventDefault();
    canvas.value.save();
}

function appendReply(content) {
    if (store.generatingDraft) return;
    store.openWritingWorkspace();
    panel.value.article.append = content;
}

async function editPublication() {
    const current = canvas.value;
    await openTab('article');
    if (current && current === canvas.value) current.openPublishDialog();
}

watch(() => panel.value.visible, visible => {
    canvasVisible.value = visible;
    if (!visible) full.value = false;
}, { immediate: true });

// A saved plan is ready to open, but its follow-up prompt should stay on screen on phones.
watch([() => store.openPlanDocument, () => store.generatingDraft, () => panel.value.visible],
    ([plan, running, visible], [previous, wasRunning, wasVisible]) => {
        if (!singlePane?.matches || !visible || !plan || running || panel.value.tab !== 'outline') return;
        if (wasRunning || (!wasVisible && plan !== previous)) panel.value.visible = false;
    });

async function restoreThread(id) {
    full.value = false;
    await store.hydrateSession(id);
    if (singlePane?.matches && store.sessionId === id && !store.generatingDraft) panel.value.visible = false;
}

async function switchArticle() {
    const current = panel.value;
    if (!await canvas.value?.confirmNavigation() || current !== panel.value) return;
    current.article = current.pending;
    current.pending = null;
}

const positiveId = value => {
    const id = Number(value);
    return Number.isSafeInteger(id) && id > 0 ? id : null;
};

// After deletion only the URL changes. Keep the current canvas and unsent message in place.
const clearingDeletedWorkspace = (previous, next) =>
    previous && !next && !store.sessionId && !store.activeWorkspaceId;

// A new thread in the same article keeps the live editor. Session URLs never choose a tool target.
onBeforeRouteLeave(async (to, from) => {
    if (await canvas.value?.confirmNavigation() === false) return false;
    // Keep the unsent request in this layout only, never in the settings URL or local storage.
    if (to.name === 'AgentModels') {
        const savedId = panel.value.article?.articleId;
        const path = !from.params.sessionId && from.query.articleId === 'new' && savedId
            ? router.resolve({ name: 'AgentStudio', query: { ...from.query, articleId: savedId } }).fullPath
            : from.fullPath;
        studioReturn.value = { path, text: store.messageDraft };
    }
});
onBeforeRouteUpdate((to, from) => {
    if (!from.params.sessionId && store.sessionId && positiveId(to.params.sessionId) === store.sessionId) return;
    const nextId = positiveId(to.params.sessionId);
    if (!nextId && clearingDeletedWorkspace(from.query.workspaceId, to.query.workspaceId)) return;
    const nextArticle = nextId ? store.articleOfSession(nextId) : positiveId(to.query.articleId);
    if (nextArticle && nextArticle === panel.value.article?.articleId
        && !panel.value.article.moderationId && !to.query.moderationId) return;
    if (to.params.sessionId !== from.params.sessionId || to.query.articleId !== from.query.articleId
        || to.query.moderationId !== from.query.moderationId || to.query.workspaceId !== from.query.workspaceId
        || (!nextId && to.query.focus !== from.query.focus)) return canvas.value?.confirmNavigation();
});

watch([() => route.params.sessionId, () => route.query.articleId, () => route.query.moderationId,
    () => route.query.workspaceId, () => route.query.focus],
    ([session, article, moderation, workspace], [, , , previousWorkspace]) => {
        const id = positiveId(session);
        if (id) {
            if (id !== store.sessionId) void restoreThread(id);
            return;
        }
        if (clearingDeletedWorkspace(previousWorkspace, workspace)) return;
        const articleId = positiveId(article);
        const workspaceId = moderation ? null : positiveId(workspace);
        if (!store.sessionId && articleId && articleId === panel.value.article?.articleId
            && store.activeWorkspaceId === workspaceId && !moderation && !panel.value.article.moderationId) {
            if (articleId !== store.targetArticleId) {
                store.openWorkspaceArticle(articleId);
                void store.refreshWorkspaceContext();
            }
            return;
        }
        full.value = false;
        store.resetStudioState(moderation ? null : articleId, workspaceId);
        if (articleId) store.openWorkspaceArticle(articleId, positiveId(moderation));
        else if (article === 'new') store.openWorkspaceArticle(null);
        if (!moderation) void store.refreshWorkspaceContext();
    }, { immediate: true });

onMounted(() => {
    const previous = studioReturn.value;
    studioReturn.value = null;
    if (previous?.path === route.fullPath && !store.messageDraft) store.messageDraft = previous.text;
    // The section navigation and the route mount together. Wait for its target before teleporting.
    sidebarReady.value = true;
    modelPreferences.ensureProviders().then(() => {
        const providerId = modelPreferences.activeProvider?.id;
        if (providerId) modelPreferences.loadCatalog(providerId);
    });
    store.refreshSessionHistory();
    store.connectWebSocket();
});

onBeforeUnmount(() => {
    full.value = false;
    canvasVisible.value = false;
    store.disconnectWebSocket();
});
</script>

<style scoped>
div.workspace-layout {
    container: studio / inline-size;
    display: flex;
    flex-direction: row;
    width: 100%;
    min-width: 0;
    height: var(--workspace-viewport-height, 100dvh);
    max-height: var(--workspace-viewport-height, 100dvh);
    overflow: hidden;
    color: var(--text-color-primary);
    background: var(--bg-color-white);
}

.studio-chat { flex: 1; min-width: 0; }
.studio-chat, .writing-workspace { --workspace-edge: 12px; }
.studio-chat :deep(.chat-toolbar) { padding-inline-end: var(--workspace-edge); }
.is-split .studio-chat { --chat-gutter: clamp(12px, 2cqi, 26px); }
.is-split .studio-chat :deep(.is-standalone-welcome .welcome-title) { font-size: clamp(23px, 2.4cqi, 34px); }
.writing-workspace {
    flex: 0 0 58%;
    display: flex;
    flex-direction: column;
    min-width: 0;
    border-inline-start: 1px solid var(--border-color-base);
}
.is-full .studio-chat { display: none; }
.is-full .writing-workspace { flex-basis: 100%; border: 0; }
.article-page {
    display: flex;
    flex-direction: column;
    flex: 1;
    min-height: 0;
}
.workspace-notice, .generating {
    display: flex;
    align-items: center;
    gap: 4px;
}
.workspace-toggle, .workspace-notice button, .article-page .document-view button {
    display: inline-flex;
    flex: none;
    justify-content: center;
    align-items: center;
    gap: 6px;
    padding: 0 9px;
    min-height: 34px;
    border: 0;
    border-radius: 8px;
    color: var(--text-color-regular);
    background: transparent;
    font-size: 13px;
    cursor: pointer;
}
.workspace-toggle:disabled, .workspace-notice button:disabled { opacity: .5; cursor: default; }
.workspace-toggle svg { width: 17px; height: 17px; }
.workspace-toggle:hover {
    color: var(--text-color-primary);
    background: var(--workspace-selection, var(--bg-color-base));
}
.workspace-notice, .generating {
    padding: 8px 16px;
    font-size: 13px;
    flex-wrap: wrap;
    background: var(--bg-color-base);
}
.workspace-notice span, .generating span { margin-inline-end: auto; }
.workspace-notice button, .article-page .document-view button { color: var(--color-primary-active); }
.writing-workspace :deep(.document-view) {
    width: min(100%, 850px);
    margin-inline: auto;
    padding: 16px clamp(16px, 3cqi, 48px) 48px;
    overflow: auto;
    overflow-wrap: anywhere;
    overscroll-behavior: contain;
}
.writing-workspace :deep(.document-view > h2) { font-size: 22px; margin: 12px 0 24px; }
@container studio (min-width: 970px) {
    .is-split:not(.is-full) .writing-workspace:has(.outline-toggle[aria-expanded="true"]) { flex-basis: 61%; }
}
@container studio (max-width: 699px) {
    .is-split .studio-chat { display: none; }
    .writing-workspace { flex-basis: 100%; border: 0; }
    .studio-chat, .writing-workspace { --workspace-edge: 7px; }
}
</style>
