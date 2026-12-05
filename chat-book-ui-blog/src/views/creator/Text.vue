<template>
    <div class="editor-layout">
        <CreativeHeader class="site-header">
            <template #actions>
                <div class="editor-header-actions">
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
                    v-if="!layoutState.isMobile"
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
                        <div class="title-area">
                            <input
                                type="text"
                                v-model="title"
                                placeholder="请输入文章标题"
                                class="title-input"

                            />
                        </div>

                        <div class="summary-area">
                            <div class="summary-area__header">
                                <span class="summary-area__label">文章摘要</span>
                                <span class="summary-area__hint">
                                    可先手写摘要，也可在发布前再让 AI 提取。
                                </span>
                            </div>
                            <textarea
                                v-model="publishForm.abstractText"
                                class="summary-textarea"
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
                    </div>
                </div>
            </div>

            <div
                v-if="!layoutState.isMobile"
                class="layout-splitter"
                v-show="layoutState.rightOpen"
                @mousedown.prevent="startDrag('right')"
            ></div>

            <div
                v-if="!layoutState.isMobile"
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
                v-if="layoutState.isMobile"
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

        <div v-if="layoutState.isMobile" class="mobile-fab-container">
            <button class="mobile-ai-fab" @click="toggleRight">
                <UiIcon><MagicStick /></UiIcon>
            </button>
        </div>

        <PublishDialog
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
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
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
} = useEditorLogic();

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

onBeforeRouteLeave(async (to) => {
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
