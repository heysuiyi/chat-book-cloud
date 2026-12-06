<template>
    <div class="editor-layout">
        <CreativeHeader class="site-header">
            <template #actions>
                <div class="editor-header-actions">
                    <UiButton v-if="revisionMode"
                        class="editor-header-btn editor-header-btn--accent" aria-label="提交修订审核"
                        :disabled="revisionLoading || !!revisionLoadError" :loading="isSaving"
                        @click="openRevisionSubmission"
                    >提交修订审核</UiButton>
                    <template v-else>
                        <UiButton
                            class="editor-header-btn editor-header-btn--secondary"
                            aria-label="保存草稿"
                            :class="{ 'mobile-icon-btn': layoutState.isMobile }"
                            :loading="isSaving"
                            @click="saveContent"
                        >
                            <UiIcon v-if="layoutState.isMobile"><DocumentChecked /></UiIcon>
                            <span v-else>保存草稿</span>
                        </UiButton>
                        <UiButton
                            class="editor-header-btn editor-header-btn--accent"
                            aria-label="发布文章"
                            :class="{ 'mobile-icon-btn': layoutState.isMobile }"
                            @click="publishContent"
                        >
                            <UiIcon v-if="layoutState.isMobile"><Promotion /></UiIcon>
                            <span v-else>发布文章</span>
                        </UiButton>
                    </template>
                </div>
            </template>
        </CreativeHeader>

        <div class="text-toolbar">
            <div class="toolbar-wrapper">
                <TiptapToolbar
                    v-if="editor"
                    :editor="editor"
                    class="glass-toolbar"
                    @toggle-toc="toggleLeft"
                    :tocVisible="layoutState.leftOpen"
                    :spellcheck-enabled="spellcheckEnabled"
                    @toggle-spellcheck="toggleSpellcheck"
                />
                <div class="toolbar-meta">
                    <div class="status-bar">
                        <div class="status-indicator" :class="{ 'saving': saveState === 'saving' }"></div>
                        <span class="status-text">{{ statusText }}</span>
                    </div>
                    <div class="word-count-chip">
                        <span class="word-count-label">字数</span>
                        <span class="word-count-value">{{ wordCount }}</span>
                    </div>
                </div>
                <UiButton
                    v-if="!revisionMode && !layoutState.isMobile"
                    @click="toggleRight"
                    size="small"
                    class="sidebar-toggle-btn"
                    :class="{ 'is-open': layoutState.rightOpen }"
                >
                    <span class="sidebar-toggle-btn__badge">AI</span>
                    <span class="sidebar-toggle-btn__label">智能助手</span>
                    <span class="sidebar-toggle-btn__status" :class="{ 'is-active': layoutState.rightOpen }">
                        {{ layoutState.rightOpen ? '已展开' : '打开' }}
                    </span>
                </UiButton>
            </div>
        </div>

        <div
            class="editor-container"
            ref="containerRef"
            @mousemove="handleMouseMove"
            @mouseup="onMouseUp"
            @mouseleave="onMouseUp"
        >
            <div
                v-if="!layoutState.isMobile"
                class="layout-left"
                :class="{ 'is-dragging': dragging === 'left' }"
                v-show="layoutState.leftOpen"
                :style="{ width: layoutState.leftWidth + '%' }"
            >
                <ArticleToc v-if="editor" :editor="editor" />
            </div>

            <UiOverlay
                v-if="layoutState.isMobile"
                v-model="layoutState.leftOpen"
                title="文档大纲"
                direction="ltr"
                size="70%"
            >
                <div @click="setTimeout(() => layoutState.leftOpen = false, 100)">
                    <ArticleToc v-if="editor" :editor="editor" />
                </div>
            </UiOverlay>

            <div
                v-if="!layoutState.isMobile"
                class="layout-splitter"
                v-show="layoutState.leftOpen"
                @mousedown.prevent="startDrag('left')"
            ></div>

            <div class="layout-content" :class="{ 'is-dragging': dragging }" :style="{ width: contentWidth + '%' }">
                <div class="scroll-area">
                    <div class="main-content">
                        <UiRequestState v-if="revisionLoading" state="loading" message="正在读取修订稿…" />
                        <UiRequestState v-else-if="revisionLoadError" state="error" :message="revisionLoadError" @retry="loadModerationRevision" />
                        <template v-else>
                            <div class="title-area">
                                <input
                                    type="text"
                                    v-model="title"
                                    placeholder="请输入文章标题"
                                    class="title-input"
                                    :maxlength="revisionMode ? 48 : undefined"
                                    :readonly="revisionMode && isSaving"

                                />
                            </div>

                            <div class="summary-area">
                                <div class="summary-area__header">
                                    <span class="summary-area__label">文章摘要</span>
                                    <span class="summary-area__hint">
                                        {{ revisionMode ? '审核通过后将采用此摘要。' : '可先手写摘要，也可在发布前再让 AI 提取。' }}
                                    </span>
                                </div>
                                <textarea
                                    v-model="publishForm.abstractText"
                                    class="summary-textarea"
                                    :maxlength="revisionMode ? 255 : undefined"
                                    :readonly="revisionMode && isSaving"
                                    placeholder="先写一句你希望文章最终留下的核心结论。"

                                />
                            </div>

                            <RichTextEditor
                                :editor="editor"
                                class="main-content-editor"
                                placeholder="请输入内容..."
                                variant="article"

                                :theme="articleTheme"
                            />
                        </template>
                    </div>
                </div>
            </div>

            <div
                v-if="!revisionMode && !layoutState.isMobile"
                class="layout-splitter"
                v-show="layoutState.rightOpen"
                @mousedown.prevent="startDrag('right')"
            ></div>

            <div
                v-if="!revisionMode && !layoutState.isMobile"
                class="layout-right"
                :class="{ 'is-dragging': dragging === 'right' }"
                v-show="layoutState.rightOpen"
                :style="{ width: layoutState.rightWidth + '%' }"
            >
                <EditorAiPanel
                    :editor="editor"
                    :title="title"
                    :summary="publishForm.abstractText"
                    :article-id="articleId"
                    :session-id="creativeSessionId"
                    @conversation="rememberEditorConversation"
                    @close="toggleRight"
                />
            </div>

            <UiOverlay
                v-if="!revisionMode && layoutState.isMobile"
                v-model="layoutState.rightOpen"
                class="editor-ai-drawer"
                title="AI 编辑助手"
                direction="btt"
                size="80dvh"
            >
                <EditorAiPanel
                    :editor="editor"
                    :title="title"
                    :summary="publishForm.abstractText"
                    :article-id="articleId"
                    :session-id="creativeSessionId"
                    @conversation="rememberEditorConversation"
                    @close="toggleRight"
                />
            </UiOverlay>
        </div>

        <div v-if="!revisionMode && layoutState.isMobile" class="mobile-fab-container">
            <button class="mobile-ai-fab" @click="toggleRight">
                <UiIcon><MagicStick /></UiIcon>
            </button>
        </div>

        <PublishDialog
            v-if="!revisionMode"
            v-model="publishDialogVisible"
            :publish-form="publishForm"
            :category-options="categoryOptions"
            :author-tag-options="authorTagOptions"
            @change-author-tags="handleAuthorTagsChange"
            @search-author-tags="handleAuthorTagSearch"
            @extract-summary="handleExtractSummary"
            :summary-generating="summaryGenerating"
            :handle-cover-upload="handleCoverUpload"
            :before-cover-upload="beforeCoverUpload"
            @confirm="confirmPublish"
        />
        <UiOverlay v-else v-model="revisionDialogVisible" title="提交修订审核" width="min(32rem, calc(100vw - 2rem))"
            destroy-on-close :close-on-click-modal="!isSaving">
            <form class="revision-submit-form" @submit.prevent="sendModerationRevision(revisionReason)">
                <p>标题、摘要和正文将作为本次送审版本。审核期间文章继续下架。</p>
                <label>
                    <span>修改说明</span>
                    <UiInput v-model="revisionReason" type="textarea" :rows="4" maxlength="500" required autofocus :disabled="isSaving" />
                </label>
                <p v-if="revisionSubmitError" role="alert">{{ revisionSubmitError }}</p>
                <div class="revision-submit-actions">
                    <UiButton native-type="submit" type="primary" :disabled="!revisionReason.trim()" :loading="isSaving">确认送审</UiButton>
                    <UiButton :disabled="isSaving" @click="revisionDialogVisible = false">取消</UiButton>
                </div>
            </form>
        </UiOverlay>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { computed, ref } from 'vue';
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router';
import { useEditorLogic } from './_hooks/useEditorLogic.js';
import { CATEGORY_NAMES } from '@/constants';
import CreativeHeader from '@/views/creator/components/CreativeHeader.vue';
import TiptapToolbar from '@/views/creator/components/TiptapToolbar.vue';
import EditorAiPanel from '@/views/creator/components/EditorAiPanel.vue';
import PublishDialog from '@/views/creator/components/PublishDialog.vue';
import ArticleToc from '@/views/article/components/ArticleToc.vue';
import RichTextEditor from '@/components/common/rich-text/RichTextEditor.vue';
import { useSiteTheme } from '@/composables/useSiteTheme.js';
import { confirmAction } from '@/utils/feedback.js';
import { FileCheck as DocumentChecked, Send as Promotion, WandSparkles as MagicStick } from '@/components/ui/icons.js';

const containerRef = ref(null);
const { revisionMode } = defineProps({ revisionMode: Boolean });
const revisionDialogVisible = ref(false);
const revisionReason = ref('');

const {
    title,
    wordCount,
    publishDialogVisible,
    publishForm,
    authorTagOptions,
    layoutState,
    dragging,
    isSaving,
    summaryGenerating,
    saveState,
    statusText,
    contentWidth,
    editor,
    spellcheckEnabled,
    hasUnsavedChanges,
    userId,
    articleId,
    revisionLoading,
    revisionLoadError,
    revisionSubmitError,
    loadModerationRevision,
    sendModerationRevision,
    setAuthorTags,
    handleAuthorTagSearch,
    handleCoverUpload,
    beforeCoverUpload,
    handleExtractSummary,
    toggleLeft,
    toggleRight,
    startDrag,
    onMouseMove,
    onMouseUp,
    toggleSpellcheck,
    submitSaveDraft,
    confirmPublish,
    clearDraft,
} = useEditorLogic({ revisionMode });

const categoryOptions = CATEGORY_NAMES;
const { articleTheme } = useSiteTheme();
const router = useRouter();
const route = useRoute();
const creativeSessionId = computed(() => {
    const raw = route.query?.sessionId;
    const id = typeof raw === 'string' ? Number(raw) : 0;
    return Number.isSafeInteger(id) && id > 0 ? id : null;
});

const rememberEditorConversation = (sessionId) => {
    if (!articleId.value && sessionId && !creativeSessionId.value) {
        return router.replace({ query: { ...route.query, sessionId } });
    }
};

const handleMouseMove = (event) => {
    onMouseMove(event, containerRef.value);
};

const handleAuthorTagsChange = (value) => {
    setAuthorTags(value);
};

const saveContent = async () => {
    await submitSaveDraft(true);
};

const publishContent = async () => {
    publishDialogVisible.value = true;
};

function openRevisionSubmission() {
    revisionSubmitError.value = '';
    revisionDialogVisible.value = true;
}

async function confirmDiscardRevision() {
    if (isSaving.value) return false;
    if (!hasUnsavedChanges.value) return true;
    return confirmAction('当前修订尚未送审。确定放弃并离开吗？', '放弃修订', {
        confirmButtonText: '放弃并离开', cancelButtonText: '继续编辑', type: 'warning'
    }).then(() => true, () => false);
}

onBeforeRouteLeave(async (to) => {
    if (revisionMode) return confirmDiscardRevision();
    if (!hasUnsavedChanges.value) return true;

    await confirmAction(
        '您有未保存的修改，是否保存草稿？',
        '离开页面',
        {
            confirmButtonText: '保存草稿',
            cancelButtonText: '放弃修改',
            distinguishCancelAndClose: true,
            beforeClose: (action, instance, done) => {
                if (action === 'confirm') {
                    submitSaveDraft(false).then(() => {
                        router.push(to);
                    });
                    done();
                } else if (action === 'cancel') {
                    hasUnsavedChanges.value = false;
                    if (userId.value) {
                        clearDraft(userId.value, articleId.value);
                    }
                    router.push(to);
                    done();
                } else {
                    done();
                }
            }
        }
    ).catch(() => false);

    return false;
});

onBeforeRouteUpdate(async (to, from) => {
    if (revisionMode && to.path !== from.path) return confirmDiscardRevision();
    if (to.params.id !== from.params.id) {
        if (!hasUnsavedChanges.value) return true;

        await confirmAction(
            '您有未保存的修改，是否保存草稿？',
            '离开页面',
            {
                confirmButtonText: '保存草稿',
                cancelButtonText: '放弃修改',
                distinguishCancelAndClose: true,
                beforeClose: (action, instance, done) => {
                    if (action === 'confirm') {
                        submitSaveDraft(false).then(() => {
                            router.push(to);
                        });
                        done();
                    } else if (action === 'cancel') {
                        hasUnsavedChanges.value = false;
                        if (userId.value) {
                            clearDraft(userId.value, articleId.value);
                        }
                        router.push(to);
                        done();
                    } else {
                        done();
                    }
                }
            }
        ).catch(() => false);
        return false;
    }
    return true;
});

</script>

<style scoped>
.revision-submit-form { display: grid; gap: 12px; }
.revision-submit-form p { margin: 0; }
.revision-submit-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.editor-layout.route-view {
    flex: none;
}

.editor-ai-drawer :deep(.ui-overlay__header) {
    display: none;
}

.editor-ai-drawer :deep(.ui-overlay__body) {
    padding: 0;
}

.summary-area {
    margin-bottom: 22px;
    padding: 16px 18px;
    border-radius: 20px;
    background: var(--bg-color-glass);
    border: 1px solid var(--border-color-light);
    box-shadow: var(--box-shadow-base);
}


.summary-area__header {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    gap: 12px;
    margin-bottom: 10px;
}

.summary-area__label {
    font-size: 13px;
    font-weight: 700;
    color: var(--dark-ink, #13273f);
    letter-spacing: 0.04em;
}

.summary-area__hint {
    font-size: 12px;
    color: var(--dark-muted, rgba(19, 39, 63, 0.5));
}

.summary-textarea {
    width: 100%;
    min-height: 88px;
    resize: vertical;
    border: none;
    outline: none;
    background: transparent;
    font-family: inherit;
    font-size: 14px;
    line-height: 1.7;
    color: var(--dark-ink, #13273f);
}

@media (max-width: 900px) {
    .summary-area__header {
        flex-direction: column;
    }


}
</style>
