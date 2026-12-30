<template>
    <section ref="root" class="draft-canvas" aria-label="文章画布">
        <UiRequestState v-if="loading" state="loading" message="正在读取稿件…" />
        <UiRequestState v-else-if="loadError && !article.seed?.content" state="error" :message="loadError"
            @retry="revisionMode ? loadModerationRevision() : loadArticle()" />
        <template v-else>
            <div v-if="loadError" role="alert" class="load-warning">
                {{ loadError }}，当前仅预览生成内容。
                <button type="button" @click="loadArticle()">重试</button>
            </div>
            <header class="canvas-titlebar">
                <input v-model="title" type="text" class="title-input" aria-label="文章标题"
                    placeholder="输入文章标题" maxlength="48" :readonly="locked" />
                <div class="canvas-meta" role="group" aria-label="文章状态">
                    <span v-if="!loadError" role="status" :class="{ submitted: published, 'save-error': saveState === 'error' }">{{ statusText }}</span>
                    <span v-if="currentVersionNo" title="文章版本">v{{ currentVersionNo }}</span>
                    <span>{{ wordCount }} 字</span>
                </div>
                <template v-if="!published && !loadError">
                    <button type="button" class="canvas-action" :aria-label="previewLabel" :title="previewLabel"
                        :aria-pressed="previewing" @click="previewing = !previewing">
                        <component :is="previewing ? PenLine : Eye" aria-hidden="true" />
                    </button>
                    <UiButton v-if="revisionMode" type="primary" aria-label="提交修订审核"
                        :loading="isSaving" @click="openRevisionSubmission">提交修订审核</UiButton>
                    <template v-else>
                        <UiButton aria-label="保存草稿" title="保存草稿 (Ctrl+S)" :loading="isSaving && !publishing"
                            :disabled="publishing" @click="save">保存</UiButton>
                        <UiButton type="primary" aria-label="发布文章" :loading="publishing" :disabled="isSaving"
                            @click="openPublishDialog">发布</UiButton>
                    </template>
                </template>
                <UiButton v-else-if="!loadError && articleStatus === ARTICLE_STATUS.PUBLISHED && !revisionMode"
                    :loading="isSaving" @click="unpublishForEditing">撤回并编辑</UiButton>
                <button type="button" class="canvas-action outline-toggle" :aria-label="outlineLabel" :title="outlineLabel"
                    :aria-expanded="showOutline" aria-controls="article-outline" @click="toggleOutline">
                    <ListTree aria-hidden="true" />
                </button>
            </header>
            <div v-if="editor && !locked" class="format-row">
                <TiptapToolbar :editor="editor" :spellcheck-enabled="spellcheckEnabled"
                    @toggle-spellcheck="toggleSpellcheck" />
            </div>
            <div class="canvas-body">
                <div class="writing-surface">
                    <div class="scroll-area custom-scrollbar">
                        <div class="paper">
                            <p v-if="revisionMode && locked && publishForm.abstractText" class="summary">{{ publishForm.abstractText }}</p>
                            <label v-else-if="revisionMode && !locked" class="summary">
                                文章摘要
                                <textarea v-model="publishForm.abstractText" rows="3" maxlength="255"
                                    placeholder="简要介绍文章内容" :readonly="locked"></textarea>
                            </label>
                            <RichTextEditor :editor="editor" :editable="!locked" variant="article" :theme="articleTheme" />
                        </div>
                    </div>
                </div>
                <button v-if="showOutline && narrow" class="outline-shade" type="button" tabindex="-1"
                    aria-label="关闭大纲" @click="toggleOutline"></button>
                <ResizablePane v-if="editor" v-show="showOutline" id="article-outline" label="文章大纲" class="outline"
                    :disabled="!showOutline || narrow" :min-width="146" :max-width="width => Math.min(width * 0.4, 400)"
                    @keydown.esc.stop="toggleOutline">
                    <ArticleToc ref="toc" :editor="editor" @navigate="closeCompactOutline" />
                </ResizablePane>
            </div>
        </template>

        <PublishDialog v-if="!revisionMode && publishDialogVisible"
            v-model="publishDialogVisible" :publish-form="publishForm" :category-options="CATEGORY_NAMES"
            :author-tag-options="authorTagOptions" @change-author-tags="setAuthorTags"
            @search-author-tags="handleAuthorTagSearch" @extract-summary="handleExtractSummary"
            :summary-generating="summaryGenerating" :saving="isSaving" @confirm="confirmPublish" />
        <UiOverlay v-if="revisionMode" v-model="revisionDialogVisible" title="提交修订审核"
            width="min(32rem, calc(100vw - 2rem))" destroy-on-close :dismissible="!isSaving">
            <form class="revision-submit-form" @submit.prevent="submitRevision">
                <p>标题、摘要和正文将作为本次送审版本。审核期间文章继续下架。</p>
                <label>修改说明
                    <UiInput v-model="revisionReason" type="textarea" :rows="4" maxlength="500" required autofocus :disabled="isSaving" />
                </label>
                <p v-if="revisionSubmitError" role="alert">{{ revisionSubmitError }}</p>
                <div>
                    <UiButton native-type="submit" type="primary" :disabled="!revisionReason.trim()" :loading="isSaving">确认送审</UiButton>
                    <UiButton :disabled="isSaving" @click="revisionDialogVisible = false">取消</UiButton>
                </div>
            </form>
        </UiOverlay>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { Eye, PenLine } from '@/components/ui/icons.js';
import ListTree from '@lucide/vue/dist/esm/icons/list-tree.mjs';
import { CATEGORY_NAMES } from '@/constants';
import ArticleToc from '@/views/article/components/ArticleToc.vue';
import RichTextEditor from '@/components/common/rich-text/RichTextEditor.vue';
import { buildRichTextEditorHtml } from '@/components/common/rich-text/content-pipeline.js';
import { useSiteTheme } from '@/composables/useSiteTheme.js';
import { notify } from '@/utils/feedback.js';
import { useEditorLogic } from '../../_hooks/useEditorLogic.js';
import { ARTICLE_STATUS } from '../../_utils/constants.js';
import TiptapToolbar from '../TiptapToolbar.vue';
import PublishDialog from '../PublishDialog.vue';
import ResizablePane from './ResizablePane.vue';

const { article } = defineProps({ article: { type: Object, required: true } });
const revisionMode = Boolean(article.moderationId);
const { articleTheme } = useSiteTheme();
const {
    title, wordCount, publishDialogVisible, publishForm, authorTagOptions, isSaving, publishing, published,
    articleLoading, articleLoadError, loadArticle, summaryGenerating, saveState, statusText, editor, spellcheckEnabled,
    revisionLoading, revisionLoadError, revisionSubmitError, loadModerationRevision, sendModerationRevision,
    setAuthorTags, handleAuthorTagSearch, handleExtractSummary,
    toggleSpellcheck, submitSaveDraft, renameTitle, openPublishDialog, confirmPublish, confirmNavigation,
    articleStatus, currentVersionNo, unpublishForEditing
} = useEditorLogic(article);
const toc = ref(null);
const loading = computed(() => articleLoading.value || revisionLoading.value);
const loadError = computed(() => articleLoadError.value || revisionLoadError.value);
const publication = computed(() => {
    if (revisionMode || loading.value || loadError.value || published.value || !editor.value) return null;
    return {
        ...publishForm.value, title: title.value, empty: editor.value.isEmpty,
        articleId: article.articleId, version: currentVersionNo.value
    };
});
const previewing = ref(false);
const previewLabel = computed(() => previewing.value ? '返回编辑' : '预览文章');
const readOnly = computed(() => published.value || publishing.value || !!loadError.value || (revisionMode && isSaving.value));
const canSave = computed(() => !revisionMode && !readOnly.value && !loading.value);
defineExpose({ confirmNavigation, title, renameTitle, toc, wordCount, loading, loadError, published,
    publication, openPublishDialog, canSave, save });
const locked = computed(() => readOnly.value || previewing.value);
const revisionReason = ref('');
const revisionDialogVisible = ref(false);
const root = ref(null);
const narrow = ref(false);
const outlinePreference = ref(null);
const showOutline = computed(() => outlinePreference.value ?? !narrow.value);
const outlineLabel = computed(() => showOutline.value ? '隐藏大纲' : '显示大纲');
let observer;

onMounted(() => {
    if (typeof ResizeObserver === 'undefined') return;
    observer = new ResizeObserver(([entry]) => {
        const width = entry.contentRect.width;
        if (!width || narrow.value === (width < 560)) return;
        narrow.value = width < 560;
        outlinePreference.value = null;
    });
    observer.observe(root.value);
});
onBeforeUnmount(() => observer?.disconnect());

function toggleOutline() {
    outlinePreference.value = !showOutline.value;
}
function closeCompactOutline() {
    if (narrow.value) outlinePreference.value = false;
}

function save() {
    if (canSave.value) return submitSaveDraft(true);
}
function openRevisionSubmission() {
    revisionSubmitError.value = '';
    revisionDialogVisible.value = true;
}
async function submitRevision() {
    if (await sendModerationRevision(revisionReason.value)) revisionDialogVisible.value = false;
}

// A reply may be selected before the lazy editor or the article has finished loading.
watch([editor, loading, () => article.append], ([instance, pending, content]) => {
    if (!instance || pending || !content) return;
    article.append = null;
    if (readOnly.value) {
        notify.warning('当前稿件不可编辑，未追加内容');
        return;
    }
    previewing.value = false;
    instance.chain().insertContentAt(instance.state.doc.content.size, buildRichTextEditorHtml(content, 'markdown')).focus('end').run();
}, { flush: 'post', immediate: true });
</script>

<style scoped>
.draft-canvas, .writing-surface {
    display: flex;
    flex-direction: column;
    flex: 1;
    min-height: 0;
    min-width: 0;
}
.draft-canvas {
    container: canvas / inline-size;
    --writing-inset: clamp(12px, 2cqi, 18px);
    --canvas-action-size: 32px;
}
@media (pointer: coarse) {
    .draft-canvas { --canvas-action-size: 40px; }
}
.canvas-titlebar, .format-row {
    padding: 5px var(--workspace-edge) 5px var(--writing-inset);
    border-bottom: 1px solid var(--border-color-base);
}
.canvas-titlebar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
}
.format-row { padding-block: 2px; }
.title-input {
    flex: 1;
    min-width: 0;
    height: 32px;
    padding: 0;
    border: 0;
    border-radius: 0;
    outline: 0;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    font-size: clamp(17px, 2.6cqi, 20px);
    font-weight: 650;
    text-overflow: ellipsis;
}
.title-input:focus-visible { box-shadow: inset 0 -1px var(--color-primary); }
.title-input::placeholder { color: var(--text-color-placeholder); }
.canvas-titlebar .ui-button { flex: none; min-height: var(--canvas-action-size); padding-inline: 14px; border-radius: 8px; }
.load-warning { background: var(--bg-color-base); font-size: 13px; padding: 10px 16px; }
.load-warning button { color: var(--color-primary); background: transparent; border: none; cursor: pointer; }
.canvas-body {
    position: relative;
    display: flex;
    flex: 1;
    min-height: 0;
    overflow: hidden;
}
.scroll-area { min-height: 0; flex: 1; overflow: auto; overscroll-behavior: contain; }
.paper {
    display: flex;
    flex-direction: column;
    min-height: 100%;
    width: min(100%, 840px);
    margin-inline: auto;
    padding: clamp(18px, 3.4cqi, 28px) clamp(16px, 3.4cqi, 28px) 48px;
}
.paper :deep(.ProseMirror) { min-height: 100%; flex: 1; }
.paper :deep(.content-theme[data-readonly="false"] .ProseMirror) {
    --content-font-size: clamp(.9375rem, 2.6cqi, 1rem);
    --content-line-height: 1.8;
    --content-block-gap: .625rem;
}
.paper :deep(.content-theme[data-readonly="false"] .rich-text-viewer__body .ProseMirror h2) {
    font-size: clamp(1.125rem, 3.4cqi, 1.4375rem);
    line-height: 1.45;
    margin-block: 1.3em .5em;
    letter-spacing: -.015em;
}
.paper :deep(.content-theme[data-readonly="false"] .rich-text-viewer__body .ProseMirror > p) {
    margin-block: 0 10px;
}
.paper :deep(.content-theme[data-readonly="false"] .rich-text-viewer__body .ProseMirror blockquote) {
    margin: 14px 0 0;
    padding: 12px 15px;
    background: var(--workspace-selection);
    color: var(--color-primary-active);
    border: none;
    border-inline-start: 3px solid var(--color-primary);
    border-radius: 0 7px 7px 0;
    box-shadow: none;
    font-size: .94em;
    font-weight: 550;
    line-height: 1.7;
}
.paper :deep(.content-theme[data-readonly="false"] .ProseMirror blockquote::before) { content: none; }
.paper :deep(.content-theme[data-readonly="false"] .ProseMirror blockquote > p) {
    color: inherit;
    margin-block: 0;
}
.paper :deep(.content-theme[data-readonly="false"] .ProseMirror blockquote > p + p) { margin-top: .5em; }
.paper :deep(.content-theme[data-content-style="light"][data-readonly="false"] .ProseMirror h2::before) {
    width: .72em;
    height: .72em;
    top: .35em;
    background: var(--color-primary);
    box-shadow: none;
}
.paper :deep(.content-theme[data-readonly] .rich-text-viewer__body .ProseMirror > :first-child) { margin-top: 0; }
.summary { display: grid; gap: 8px; margin-bottom: 22px; color: var(--text-color-secondary); font-size: 13px; }
.summary textarea {
    padding: 10px;
    background: var(--bg-color-base);
    border: 1px solid var(--border-color-light);
    border-radius: 8px;
    color: var(--text-color-regular);
    font: inherit;
    line-height: 1.7;
    resize: vertical;
}
.outline {
    position: relative;
    flex: 0 0 var(--pane-width, clamp(146px, 25%, 236px));
    min-width: 0;
    border-inline-start: 1px solid var(--border-color-light);
    background: var(--bg-color-white);
}
.outline :deep(.article-toc) { border-radius: 0; padding-top: 0; }
.outline :deep(.toc-header) { min-height: 52px; padding: 0 12px 0 16px; margin-bottom: 2px; border: none; }
.outline :deep(.toc-title) { font-size: 14px; color: var(--text-color-primary); }
.outline :deep(.toc-content) { padding: 0; }
.outline :deep(.toc-item) { padding: 7px 6px 7px 9px; white-space: normal; overflow-wrap: anywhere; color: var(--text-color-regular); }
.outline :deep(.toc-item:is(.level-3,.level-4,.level-5,.level-6)) { padding-inline-start: 21px; }
.outline :deep(.toc-item.active) { background: var(--workspace-selection); color: var(--color-primary-active); font-weight: 600; }
.outline :deep(.empty-toc) { padding: 6px 0 0 16px; color: var(--text-color-secondary); font-size: 12px; line-height: 1.8; }
.canvas-meta {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0 10px;
    color: var(--text-color-secondary);
    font-size: 12px;
    line-height: 1.5;
    font-variant-numeric: tabular-nums;
}
.canvas-meta span { white-space: nowrap; }
.canvas-meta .save-error { color: var(--color-danger); }
@container canvas (max-width: 520px) {
    .canvas-titlebar:has(.ui-button) .title-input { flex-basis: 100%; }
    .canvas-titlebar:has(.ui-button) .canvas-meta { flex: 1; min-width: 0; }
}
.canvas-action {
    display: inline-flex;
    justify-content: center;
    align-items: center;
    min-width: 28px;
    min-height: 28px;
    border: 0;
    padding: 0 4px;
    color: var(--text-color-secondary);
    background: transparent;
    border-radius: 7px;
    font: inherit;
    cursor: pointer;
}
.canvas-action { flex: none; width: var(--canvas-action-size); height: var(--canvas-action-size); }
.canvas-action svg { width: 17px; height: 17px; }
.canvas-action:hover, .canvas-action[aria-pressed="true"] {
    background: var(--workspace-hover); color: var(--text-color-primary);
}
.outline-toggle { margin-inline-start: 2px; }
.outline-toggle[aria-expanded="true"] {
    background: var(--workspace-selection);
    color: var(--color-primary-active);
}
.revision-submit-form { display: grid; gap: 12px; }
.revision-submit-form p { margin: 0; }
.revision-submit-form > div { display: flex; flex-wrap: wrap; gap: 8px; }
@container canvas (width < 560px) {
    .canvas-titlebar .ui-button { padding-inline: 10px; }
    .outline-toggle { margin-inline-start: 0; }
    .outline-shade { position: absolute; inset: 0; border: 0; background: var(--backdrop-color); z-index: 1; }
    .outline { position: absolute; inset: 0 0 0 auto; width: min(76%, 250px); box-shadow: var(--box-shadow-hover); z-index: 2; }
}
</style>
