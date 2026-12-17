import { computed, onBeforeUnmount, onMounted, ref, unref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { notify, confirmAction } from '@/utils/feedback.js';
import { useEditor } from '@tiptap/vue-3';

import { getModerationRevisionBase, publishArticle, saveDraftArticle, submitModerationRevision } from '@/views/article/_domain/article.js';
import { getHotAuthorTags, searchAuthorTags } from '@/views/article/_domain/tag.js';
import { ARTICLE_TYPE_ENUM } from '@/constants';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';
import { API_CONFIG } from '@/config/index.js';
import { clearDraft, isDraftNewer, loadDraft, saveDraft } from '@/utils/draftStorage.js';
import { clearAgentDraftImport, extractArticleSummary, loadAgentDraftImport } from '@/views/creator/_domain/agent.js';
import {
    applyRichTextEditorAttributes,
    createRichTextEditorAttributes,
    createRichTextExtensions
} from '@/components/common/rich-text/editor-config.js';
import { buildRichTextEditorHtml } from '@/components/common/rich-text/content-pipeline.js';

import { EDITOR_CONFIG, SAVE_STATE_ENUM, SAVE_STATE_TEXT_MAP } from '../_utils/constants.js';
import { buildArticlePayload, extractTextSummarySource, hasMeaningfulContent } from '../_domain/editor.js';

import { useEditorLayout } from './useEditorLayout.js';
import { useEditorForm } from './useEditorForm.js';

export function useEditorLogic({ revisionMode = false } = {}) {
    const SPELLCHECK_STORAGE_KEY = 'chat-book-editor-spellcheck';
    const route = useRoute();
    const router = useRouter();

    const {
        layoutState,
        dragging,
        contentWidth,
        toggleLeft,
        toggleRight,
        startDrag,
        onMouseMove,
        onMouseUp
    } = useEditorLayout();

    const {
        publishDialogVisible,
        publishForm,
        authorTagOptions,
        setAuthorTags,
        setAuthorTagOptions,
        mergeAuthorTagOptions,
        handleCoverUpload,
        beforeCoverUpload
    } = useEditorForm();

    const title = ref('');
    const html = ref('');
    const wordCount = ref(0);

    const articleId = ref(route.params.id ? Number(route.params.id) : null);
    const moderationId = revisionMode ? Number(route.params.moderationId) : null;
    const revisionLoading = ref(revisionMode);
    const revisionLoadError = ref('');
    const revisionSubmitError = ref('');
    let revisionBase = null;
    const lastSavedAt = ref(null);
    const currentVersionNo = ref(null);
    const isSaving = ref(false);
    const summaryGenerating = ref(false);
    const saveState = ref(SAVE_STATE_ENUM.SAVED);
    const hasUnsavedChanges = ref(false);
    const isHydrating = ref(false);
    const spellcheckEnabled = ref(
        typeof window !== 'undefined'
            ? window.localStorage.getItem(SPELLCHECK_STORAGE_KEY) === 'true'
            : false
    );

    const cacheTimer = ref(null);
    const autosaveTimer = ref(null);
    let articleSocketService = null;
    const userId = computed(() => {
        const userInfo = JSON.parse(localStorage.getItem('userInfo') || '{}');
        return userInfo.id || null;
    });

    const statusText = computed(() => {
        if (!revisionMode) return SAVE_STATE_TEXT_MAP[saveState.value] || '未保存';
        if (revisionLoading.value) return '正在读取修订稿';
        if (revisionLoadError.value) return '稿件读取失败';
        return hasUnsavedChanges.value ? '修订未提交' : '治理下架 · 修订模式';
    });

    const editor = useEditor({
        content: '',
        editable: !revisionMode,
        extensions: createRichTextExtensions({ placeholder: '请输入内容...' }),
        onUpdate: ({ editor: editorInstance }) => {
            html.value = editorInstance.getHTML();
            wordCount.value = editorInstance.storage.characterCount.characters();
        },
        editorProps: {
            attributes: createRichTextEditorAttributes({ spellcheck: spellcheckEnabled.value })
        }
    });
    const resolvedEditor = computed(() => unref(editor));

    const setSpellcheckEnabled = (enabled) => {
        spellcheckEnabled.value = enabled;
    };

    const toggleSpellcheck = () => {
        setSpellcheckEnabled(!spellcheckEnabled.value);
    };

    watch(
        [resolvedEditor, spellcheckEnabled],
        ([editorInstance, enabled]) => {
            applyRichTextEditorAttributes(editorInstance, { spellcheck: enabled });

            if (typeof window !== 'undefined') {
                window.localStorage.setItem(SPELLCHECK_STORAGE_KEY, String(enabled));
            }
        },
        { immediate: true }
    );

    const buildCurrentPayload = () => buildArticlePayload({
        articleId: articleId.value,
        currentVersionNo: currentVersionNo.value,
        title: title.value,
        html: html.value,
        publishForm: publishForm.value,
        lastSavedAt: lastSavedAt.value
    });


    const normalizeAuthorTagOptions = (options = []) => (
        (options || [])
            .filter((item) => item && item.name)
            .map((item) => ({
                id: item.id ?? item.name,
                name: item.name
            }))
    );

    const loadTags = async () => {
        try {
            const hotTags = await getHotAuthorTags(20);
            setAuthorTagOptions(normalizeAuthorTagOptions(hotTags));
            mergeAuthorTagOptions(publishForm.value.authorTags || []);
        } catch (error) {
            console.error('加载作者标签失败:', error);
        }
    };

    const handleAuthorTagSearch = async (keyword) => {
        try {
            if (!keyword || !keyword.trim()) {
                await loadTags();
                return;
            }
            const matchedTags = await searchAuthorTags(keyword.trim(), 20);
            setAuthorTagOptions(normalizeAuthorTagOptions(matchedTags));
            mergeAuthorTagOptions(publishForm.value.authorTags || []);
        } catch (error) {
            console.error('搜索作者标签失败:', error);
        }
    };

    const applyPublishFormState = (sourceData = {}) => {
        publishForm.value.category = sourceData.category ?? null;
        publishForm.value.contentType = sourceData.contentType ?? 0;
        publishForm.value.abstractText = sourceData.abstractText || '';
        publishForm.value.articleType = sourceData.articleType || ARTICLE_TYPE_ENUM.ORIGINAL;
        publishForm.value.creationStatements = Array.isArray(sourceData.creationStatements)
            ? sourceData.creationStatements
            : [];
        publishForm.value.cover = sourceData.cover || '';
        publishForm.value.authorTags = Array.isArray(sourceData.authorTags) ? sourceData.authorTags : [];
        mergeAuthorTagOptions(publishForm.value.authorTags);
    };

    const setHydratingWindow = (active) => {
        isHydrating.value = active;
        if (active) {
            setTimeout(() => {
                isHydrating.value = false;
            }, 0);
        }
    };

    const applyEditorHtml = (nextHtml = '') => {
        setHydratingWindow(true);
        html.value = nextHtml;
        if (editor.value) {
            editor.value.commands.setContent(nextHtml, false);
            wordCount.value = editor.value.storage.characterCount.characters();
        }
    };

    const loadModerationRevision = async () => {
        revisionLoading.value = true;
        revisionLoadError.value = '';
        try {
            const base = await getModerationRevisionBase(articleId.value, moderationId);
            title.value = base.title ?? '';
            const summary = base.summary ?? '';
            publishForm.value.abstractText = summary;
            const sourceHtml = base.contentFormat === 'MARKDOWN'
                ? buildRichTextEditorHtml(base.content ?? '', 'markdown')
                : base.content ?? '';
            applyEditorHtml(sourceHtml);
            html.value = editor.value?.getHTML() ?? sourceHtml;
            revisionBase = { ...base, title: title.value, summary, editorHtml: html.value };
            hasUnsavedChanges.value = false;
            editor.value?.setEditable(true);
        } catch (error) {
            revisionLoadError.value = error?.message || '稿件读取失败，请重试';
        } finally {
            revisionLoading.value = false;
        }
    };

    const sendModerationRevision = async (reason) => {
        if (!revisionBase || isSaving.value) return;
        revisionSubmitError.value = '';
        const revisionTitle = title.value.trim();
        const summary = publishForm.value.abstractText.trim();
        const editorHtml = editor.value?.getHTML() ?? html.value;
        const bodyChanged = editorHtml !== revisionBase.editorHtml;
        const content = bodyChanged ? editorHtml : revisionBase.content ?? '';
        const contentFormat = bodyChanged ? 'HTML' : revisionBase.contentFormat;
        if (!revisionTitle || revisionTitle.length > 48 || summary.length > 255 || !content.trim()
            || (bodyChanged && editor.value?.isEmpty) || content.length > 1_000_000) {
            revisionSubmitError.value = '请填写标题和正文，并检查摘要与正文长度。';
            return;
        }
        if (!reason.trim() || reason.trim().length > 500) {
            revisionSubmitError.value = '请填写修改说明，最多 500 字。';
            return;
        }
        isSaving.value = true;
        editor.value?.setEditable(false);
        try {
            await submitModerationRevision(articleId.value, moderationId, {
                title: revisionTitle, summary, content, contentFormat, reason: reason.trim()
            });
        } catch (error) {
            revisionSubmitError.value = error?.message || '修订稿提交失败，请重试';
            return;
        } finally {
            isSaving.value = false;
            editor.value?.setEditable(true);
        }
        hasUnsavedChanges.value = false;
        notify.success('修订稿已提交审核');
        await router.push({ name: 'Profile', query: { tab: 'articles' } });
    };

    const applyCommandResult = (result, message) => {
        if (!result) return;
        articleId.value = result.articleId;
        lastSavedAt.value = result.updatedAt || null;
        currentVersionNo.value = result.currentVersionNo ?? null;
        isSaving.value = false;
        hasUnsavedChanges.value = false;
        saveState.value = result.status === 0 ? SAVE_STATE_ENUM.DRAFT : SAVE_STATE_ENUM.PUBLISHED;

        if (articleId.value && route.params.id !== String(articleId.value)) {
            router.replace({ name: 'Edit', params: { id: articleId.value }, query: route.query });
        }
        if (message) {
            notify.success(message);
        }
    };

    const sendWsMessage = (type, data) => {
        const payload = data || buildCurrentPayload();
        if (articleSocketService && articleSocketService.isConnected()) {
            articleSocketService.send(type, payload);
            return true;
        }
        return false;
    };

    const submitSaveDraft = async (showMessage) => {
        if (revisionMode) return;
        if (!hasMeaningfulContent(articleId.value, title.value, html.value)) {
            isSaving.value = false;
            saveState.value = SAVE_STATE_ENUM.SAVED;
            return;
        }
        isSaving.value = true;
        saveState.value = SAVE_STATE_ENUM.SAVING;

        const payload = buildCurrentPayload();

        if (articleSocketService && articleSocketService.isConnected()) {
            try {
                const response = await articleSocketService.sendWithAck('SAVE_DRAFT', payload, {
                    timeoutMs: EDITOR_CONFIG.ACK_TIMEOUT_MS
                });
                if (userId.value) clearDraft(userId.value, articleId.value);
                applyCommandResult(response, showMessage ? '草稿已保存' : '');
                saveState.value = SAVE_STATE_ENUM.SAVED;
                if (showMessage) router.push('/');
                return;
            } catch (error) {
                console.warn('SAVE_DRAFT ACK 超时或失败，尝试 HTTP 降级:', error.message);
            }
        }

        try {
            const result = await saveDraftArticle(payload);
            if (userId.value) clearDraft(userId.value, articleId.value);
            applyCommandResult(result, showMessage ? '草稿已保存' : '');
            saveState.value = SAVE_STATE_ENUM.SAVED;
            if (showMessage) router.push('/');
        } catch (error) {
            console.error('HTTP 降级保存失败:', error);
            saveState.value = SAVE_STATE_ENUM.ERROR;
            notify.error('保存失败，请重试');
        } finally {
            isSaving.value = false;
        }
    };

    const submitPublish = async () => {
        if (revisionMode) return;
        if (!hasMeaningfulContent(articleId.value, title.value, html.value)) {
            notify.warning('文章内容不能为空');
            return;
        }
        isSaving.value = true;
        saveState.value = SAVE_STATE_ENUM.SAVING;

        const payload = buildCurrentPayload();

        if (articleSocketService && articleSocketService.isConnected()) {
            try {
                const response = await articleSocketService.sendWithAck('PUBLISH', payload, {
                    timeoutMs: EDITOR_CONFIG.ACK_TIMEOUT_MS
                });
                if (userId.value) clearDraft(userId.value, articleId.value);
                applyCommandResult(response, '发布成功');
                saveState.value = SAVE_STATE_ENUM.PUBLISHED;
                router.push('/');
                return;
            } catch (error) {
                console.warn('PUBLISH ACK 超时或失败，尝试 HTTP 降级:', error.message);
            }
        }

        try {
            const result = await publishArticle(payload);
            if (userId.value) clearDraft(userId.value, articleId.value);
            applyCommandResult(result, '发布成功');
            saveState.value = SAVE_STATE_ENUM.PUBLISHED;
            router.push('/');
        } catch (error) {
            console.error('HTTP 发布失败:', error);
            saveState.value = SAVE_STATE_ENUM.ERROR;
            notify.error('发布失败，请重试');
        } finally {
            isSaving.value = false;
        }
    };

    const queueSaveFlow = () => {
        if (revisionMode) return;
        clearTimeout(cacheTimer.value);
        clearTimeout(autosaveTimer.value);
        hasUnsavedChanges.value = true;

        const payload = buildCurrentPayload();
        if (userId.value && hasMeaningfulContent(articleId.value, title.value, html.value)) {
            saveDraft(userId.value, articleId.value, payload);
        }

        saveState.value = SAVE_STATE_ENUM.LOCAL_CACHED;
        cacheTimer.value = setTimeout(() => {
            sendWsMessage('CACHE', payload);
        }, EDITOR_CONFIG.CACHE_DELAY_MS);

        autosaveTimer.value = setTimeout(() => {
            submitSaveDraft(false);
        }, EDITOR_CONFIG.AUTOSAVE_DELAY_MS);
    };

    const confirmPublish = () => {
        if (!title.value) return notify.warning('请输入标题');
        if (!publishForm.value.authorTags || publishForm.value.authorTags.length === 0) {
            return notify.warning('请至少填写一个作者标签');
        }
        if (!publishForm.value.articleType) {
            return notify.warning('请选择文章类型');
        }
        publishDialogVisible.value = false;
        submitPublish();
    };

    const handleExtractSummary = async () => {
        const contentSource = extractTextSummarySource(html.value);
        if (!contentSource) {
            notify.warning('请先输入正文内容');
            return;
        }

        summaryGenerating.value = true;
        try {
            const result = await extractArticleSummary({
                title: title.value,
                content: contentSource
            });
            publishForm.value.abstractText = result?.summary || '';
            if (publishForm.value.abstractText) {
                notify.success('AI 摘要已提取');
            } else {
                notify.warning('未提取到可用摘要，请手动补充');
            }
        } catch (error) {
            console.error('提取摘要失败:', error);
            notify.error('AI 摘要提取失败，请稍后重试');
        } finally {
            summaryGenerating.value = false;
        }
    };

    const applyImportedDraft = (payload) => {
        if (!payload) {
            return;
        }

        articleId.value = null;
        lastSavedAt.value = null;
        title.value = payload.title || '';
        applyPublishFormState(payload);
        applyEditorHtml(payload.content || '');
        hasUnsavedChanges.value = true;
        saveState.value = SAVE_STATE_ENUM.LOCAL_CACHED;
    };

    const connectArticleWebSocket = () => {
        const token = localStorage.getItem('token');
        const wsUrl = formatWsUrl(API_CONFIG.baseURL);
        articleSocketService = new SocketService(`${wsUrl}/api/article/ws`, token);

        articleSocketService.onOpen(() => {
            if (articleId.value) sendWsMessage('SELECT');
        });

        articleSocketService.onClose(() => console.log('已断开与文章服务器的连接'));
        articleSocketService.onError((error) => console.log('错误: ' + error.message));

        articleSocketService.on('CACHE', () => {
            isSaving.value = false;
            saveState.value = SAVE_STATE_ENUM.CACHED;
        });
        articleSocketService.on('SAVE_DRAFT', (data) => applyCommandResult(data, '草稿已保存'));
        articleSocketService.on('PUBLISH', (data) => {
            applyCommandResult(data, '发布成功');
            router.push('/');
        });
        articleSocketService.on('SELECT', async (data) => {
            if (!data) return;

            let restoreLocalDraft = false;
            if (userId.value && articleId.value) {
                const localDraft = loadDraft(userId.value, articleId.value);
                if (localDraft && isDraftNewer(localDraft, data.updatedAt)) {
                    try {
                        await confirmAction('检测到本地草稿比服务器更新，是否恢复本地版本？', '发现较新草稿', {
                            confirmButtonText: '恢复本地',
                            cancelButtonText: '使用服务器版本',
                            distinguishCancelAndClose: true
                        });
                        restoreLocalDraft = true;
                    } catch (error) {
                        clearDraft(userId.value, articleId.value);
                    }
                }
            }

            const sourceData = restoreLocalDraft ? loadDraft(userId.value, articleId.value) : data;
            setHydratingWindow(!restoreLocalDraft);
            articleId.value = sourceData.id || articleId.value;
            currentVersionNo.value = sourceData.currentVersionNo ?? data.currentVersionNo ?? null;
            title.value = sourceData.title || '';
            applyPublishFormState(sourceData);

            if (!restoreLocalDraft) lastSavedAt.value = sourceData.updatedAt || null;
            saveState.value = restoreLocalDraft
                ? SAVE_STATE_ENUM.LOCAL_CACHED
                : (sourceData.status === 0 ? SAVE_STATE_ENUM.DRAFT : SAVE_STATE_ENUM.PUBLISHED);
            hasUnsavedChanges.value = restoreLocalDraft;

            applyEditorHtml(sourceData.contentFormat === 'MARKDOWN'
                ? buildRichTextEditorHtml(sourceData.content || '', 'markdown') : sourceData.content || '');
        });

        articleSocketService.connect();
    };



    const handleBeforeUnload = (event) => {
        if (hasUnsavedChanges.value) {
            if (!revisionMode && userId.value) {
                saveDraft(userId.value, articleId.value, buildCurrentPayload());
            }
            event.preventDefault();
            event.returnValue = '';
        }
    };

    const confirmNavigation = async () => {
        if (!hasUnsavedChanges.value) return true;
        const action = await confirmAction('您有未保存的修改，是否保存草稿？', '提示', {
            confirmButtonText: '保存并离开',
            cancelButtonText: '直接离开',
            type: 'warning',
            distinguishCancelAndClose: true
        }).catch(action => action);

        if (action === 'confirm') {
            await submitSaveDraft(false);
            return true;
        }
        if (action === 'cancel') {
            return true;
        }
        return false;
    };

    if (revisionMode) {
        watch([title, html, () => publishForm.value.abstractText], () => {
            if (!revisionBase) return;
            hasUnsavedChanges.value = title.value !== revisionBase.title || html.value !== revisionBase.editorHtml
                || publishForm.value.abstractText !== revisionBase.summary;
        });
    } else {
        watch(html, (newVal, oldVal) => {
            if (!isHydrating.value && newVal !== oldVal) queueSaveFlow();
        });
    }

    onMounted(async () => {
        window.addEventListener('beforeunload', handleBeforeUnload);
        if (revisionMode) {
            if (layoutState.isMobile) layoutState.leftOpen = false;
            await loadModerationRevision();
            return;
        }
        await loadTags();
        connectArticleWebSocket();

        if (!articleId.value) {
            const importedDraft = loadAgentDraftImport();
            if (importedDraft && hasMeaningfulContent(articleId.value, importedDraft.title, importedDraft.content)) {
                applyImportedDraft(importedDraft);
                clearAgentDraftImport();
                notify.success('已导入 Agent 草稿，请继续润色并保存');
                return;
            }
        }

        if (!articleId.value && userId.value) {
            const draft = loadDraft(userId.value, 'new');
            if (draft && hasMeaningfulContent(articleId.value, draft.title, draft.content)) {
                try {
                    await confirmAction('检测到未同步的本地草稿，是否恢复？', '恢复草稿', {
                        confirmButtonText: '恢复草稿',
                        cancelButtonText: '放弃',
                        distinguishCancelAndClose: true
                    });
                    title.value = draft.title || '';
                    applyPublishFormState(draft);
                    applyEditorHtml(draft.content || '');
                    hasUnsavedChanges.value = true;
                    saveState.value = SAVE_STATE_ENUM.LOCAL_CACHED;
                } catch (error) {
                    clearDraft(userId.value, 'new');
                }
            }
        }
    });

    onBeforeUnmount(() => {
        window.removeEventListener('beforeunload', handleBeforeUnload);
        clearTimeout(cacheTimer.value);
        clearTimeout(autosaveTimer.value);
        if (editor.value) {
            editor.value.destroy();
        }
        if (articleSocketService) {
            articleSocketService.close();
            articleSocketService = null;
        }
    });

    return {
        title,
        html,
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
        queueSaveFlow,
        submitSaveDraft,
        confirmPublish,
        confirmNavigation,
        clearDraft,
    };
}
