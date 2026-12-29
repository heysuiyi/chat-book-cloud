import { computed, inject, onBeforeUnmount, onMounted, reactive, ref, toRef, unref, watch } from 'vue';
import { useEditor } from '@tiptap/vue-3';
import { Selection } from '@tiptap/pm/state';
import { notify, confirmAction } from '@/utils/feedback.js';
import { clearDraft, isDraftNewer, loadDraft, saveDraft } from '@/utils/draftStorage.js';
import {
    getModerationRevisionBase, publishArticle, queryArticle, renameArticle, saveDraftArticle, submitModerationRevision,
    unpublishArticle
} from '@/views/article/_domain/article.js';
import { getHotAuthorTags, searchAuthorTags } from '@/views/article/_domain/tag.js';
import { CREATION_STATEMENT_ENUM } from '@/constants';
import { extractArticleSummary } from '@/views/creator/_domain/agent.js';
import {
    applyRichTextEditorAttributes, createRichTextEditorAttributes, createRichTextExtensions
} from '@/components/common/rich-text/editor-config.js';
import { buildRichTextEditorHtml } from '@/components/common/rich-text/content-pipeline.js';
import { ARTICLE_STATUS, EDITOR_CONFIG, SAVE_STATE_ENUM, SAVE_STATE_TEXT_MAP } from '../_utils/constants.js';
import {
    buildArticleBody, buildArticlePayload, extractTextSummarySource, hasMeaningfulContent, readPublishForm
} from '../_domain/editor.js';
import { useEditorForm } from './useEditorForm.js';

const SPELLCHECK_STORAGE_KEY = 'chat-book-editor-spellcheck';
const { DRAFT, PENDING_REVIEW, PUBLISHED, UNPUBLISHED } = ARTICLE_STATUS;

export function useEditorLogic(workspaceArticle) {
    const { moderationId, seed } = workspaceArticle;
    const revisionMode = Boolean(moderationId);
    const account = inject('workspaceAccountProfile', null);
    const userId = computed(() => unref(account)?.userId ?? unref(account)?.id);
    const {
        publishDialogVisible, publishForm, authorTagOptions, setAuthorTags, setAuthorTagOptions,
        mergeAuthorTagOptions, handleCoverUpload, beforeCoverUpload
    } = useEditorForm();

    const article = reactive(workspaceArticle);
    article.articleId ??= seed?.articleId ?? null;
    const articleId = toRef(article, 'articleId');
    const hasUnsavedChanges = toRef(article, 'dirty', false);
    const isSaving = toRef(article, 'saving', false);
    const articleStatus = ref(null);
    const currentVersionNo = ref(null);
    const title = ref('');
    const html = ref('');
    const wordCount = ref(0);
    const articleLoading = ref(Boolean(articleId.value && !revisionMode));
    const articleLoadError = ref('');
    const revisionLoading = ref(revisionMode);
    const revisionLoadError = ref('');
    const revisionSubmitError = ref('');
    const revisionSubmitted = ref(false);
    const loading = revisionMode ? revisionLoading : articleLoading;
    const loadError = revisionMode ? revisionLoadError : articleLoadError;
    const publishing = ref(false);
    const summaryGenerating = ref(false);
    const saveState = ref(SAVE_STATE_ENUM.SAVED);
    const spellcheckEnabled = ref(localStorage.getItem(SPELLCHECK_STORAGE_KEY) === 'true');
    let lastSavedAt = null;
    let lastSavedTitle = '';
    let original = null;
    let disposed = false;
    let hydrating = false;
    let loadSequence = 0;
    let editSequence = 0;
    let autosaveTimer;

    const published = computed(() => revisionSubmitted.value
        || articleStatus.value === PENDING_REVIEW || articleStatus.value === PUBLISHED);
    const editable = computed(() => !loading.value && !loadError.value && !published.value
        && !publishing.value && !(revisionMode && isSaving.value));
    const hasContent = computed(() => hasMeaningfulContent(
        articleId.value, title.value, html.value, publishForm.value.abstractText
    ));
    const statusText = computed(() => {
        if (loading.value) return '正在读取稿件…';
        if (loadError.value) return '稿件读取失败';
        if (revisionSubmitted.value) return '修订稿已送审';
        if (revisionMode) return hasUnsavedChanges.value ? '修订未提交' : '治理下架 · 修订模式';
        if (articleStatus.value === PENDING_REVIEW) return '待审核';
        if (articleStatus.value === PUBLISHED) return '已发布';
        if (publishing.value) return '发布中…';
        if (!articleId.value && !hasUnsavedChanges.value) return '新草稿';
        const state = SAVE_STATE_TEXT_MAP[saveState.value];
        return articleStatus.value === UNPUBLISHED ? '已撤回 · ' + state : state;
    });

    const editor = useEditor({
        content: '',
        editable: editable.value,
        extensions: createRichTextExtensions({ placeholder: '开始写作，输入 / 选择格式…' }),
        onUpdate: ({ editor: instance, transaction }) => {
            if (!transaction.docChanged || !editable.value || disposed) return;
            html.value = instance.getHTML();
            wordCount.value = instance.storage.characterCount.characters();
        },
        editorProps: {
            attributes: { ...createRichTextEditorAttributes({ spellcheck: spellcheckEnabled.value }), 'aria-label': '文章正文' }
        }
    });

    watch(editable, allowed => editor.value?.setEditable(allowed, false), { flush: 'sync' });

    function toggleSpellcheck() {
        spellcheckEnabled.value = !spellcheckEnabled.value;
        applyRichTextEditorAttributes(editor.value, { spellcheck: spellcheckEnabled.value });
        localStorage.setItem(SPELLCHECK_STORAGE_KEY, String(spellcheckEnabled.value));
    }

    // Programmatic hydration is neither an edit nor an undo step.
    function hydrate(data, dirty = false) {
        hydrating = true;
        try {
            title.value = data.title ?? '';
            publishForm.value = readPublishForm(data);
            mergeAuthorTagOptions(publishForm.value.authorTags);
            const content = data.content ?? '';
            const contentFormat = data.contentFormat ?? 'HTML';
            const source = buildRichTextEditorHtml(content, contentFormat.toLowerCase());
            const instance = editor.value;
            instance.chain()
                .setContent(source, { emitUpdate: false })
                .setMeta('addToHistory', false)
                .command(({ tr }) => {
                    // The first selectable node can be an image. Keep focus in the chat.
                    tr.setSelection(Selection.atStart(tr.doc));
                    return true;
                })
                .run();
            html.value = instance.getHTML();
            wordCount.value = instance.storage.characterCount.characters();
            original = { title: title.value, summary: publishForm.value.abstractText, content, contentFormat, editorHtml: html.value };
            hasUnsavedChanges.value = dirty;
            saveState.value = dirty ? SAVE_STATE_ENUM.DIRTY : SAVE_STATE_ENUM.SAVED;
        } finally {
            hydrating = false;
        }
    }

    function previewSeed() {
        currentVersionNo.value = seed.versionNo ?? null;
        hydrate({
            ...seed, contentFormat: seed.contentFormat || 'MARKDOWN',
            creationStatements: [CREATION_STATEMENT_ENUM.AI_ASSISTED]
        }, !articleId.value);
    }

    async function loadArticle() {
        if (disposed || isSaving.value || hasUnsavedChanges.value || revisionSubmitted.value) return;
        const sequence = ++loadSequence;
        loading.value = true;
        loadError.value = '';
        try {
            if (!articleId.value) throw new Error('缺少文章编号');
            if (revisionMode) {
                const base = await getModerationRevisionBase(articleId.value, moderationId);
                if (disposed || sequence !== loadSequence) return;
                if (!base) throw new Error('修订稿不存在或已删除');
                hydrate(base);
                return;
            }
            const data = await queryArticle(articleId.value);
            if (disposed || sequence !== loadSequence) return;
            if (!data || Number(data.id) !== Number(articleId.value) || !Object.values(ARTICLE_STATUS).includes(data.status)) {
                throw new Error('稿件不存在或已删除');
            }
            if (userId.value && data.userId && Number(data.userId) !== Number(userId.value)) {
                throw new Error('只能编辑自己的文章');
            }
            articleStatus.value = data.status;
            currentVersionNo.value = data.currentVersionNo ?? null;
            article.versionNo = currentVersionNo.value;
            lastSavedAt = data.updatedAt ?? null;
            lastSavedTitle = data.title ?? '';
            const local = !published.value && loadDraft(userId.value, articleId.value);
            if (local && local.currentVersionNo === currentVersionNo.value && local.updatedAt === lastSavedAt
                && isDraftNewer(local, lastSavedAt)) {
                const action = await confirmAction('发现尚未同步的修改，是否恢复？', '恢复草稿', {
                    confirmButtonText: '恢复本地', cancelButtonText: '使用服务器版本', distinguishCancelAndClose: true
                }).catch(action => action);
                if (disposed || sequence !== loadSequence) return;
                if (action === 'confirm') {
                    hydrate({ ...data, ...local }, true);
                    return;
                }
                if (action === 'cancel') clearDraft(userId.value, articleId.value);
            }
            hydrate(data);
        } catch (error) {
            if (disposed || sequence !== loadSequence) return;
            loadError.value = error?.message || '稿件读取失败，请重试';
            if (!revisionMode && seed?.content) previewSeed();
        } finally {
            if (!disposed && sequence === loadSequence) loading.value = false;
        }
    }

    async function unpublishForEditing() {
        if (disposed || articleStatus.value !== PUBLISHED || loading.value || loadError.value || isSaving.value) return false;
        isSaving.value = true;
        try {
            const confirmed = await confirmAction('撤回后读者将无法查看这篇文章，重新发布后才会恢复。', '撤回并编辑', {
                confirmButtonText: '撤回并编辑', cancelButtonText: '取消', type: 'warning'
            }).then(() => true, () => false);
            if (!confirmed || disposed) return false;
            await unpublishArticle(articleId.value);
        } catch (error) {
            if (!disposed) notify.error(error?.message || '撤回失败，请重试');
            return false;
        } finally {
            isSaving.value = false;
        }
        // Withdrawal changes the server's optimistic lock. Read it before enabling edits.
        await loadArticle();
        if (!loadError.value) article.saved = { title: title.value, status: articleStatus.value, versionNo: currentVersionNo.value };
        return editable.value;
    }

    function buildCurrentPayload() {
        return buildArticlePayload({
            articleId: articleId.value, currentVersionNo: currentVersionNo.value, lastSavedAt,
            title: title.value, html: html.value, original, publishForm: publishForm.value
        });
    }

    function cacheChanges() {
        if (articleId.value && userId.value && !revisionMode && hasUnsavedChanges.value) {
            saveDraft(userId.value, articleId.value, buildCurrentPayload());
        }
    }

    function cancelAutosave() {
        clearTimeout(autosaveTimer);
        autosaveTimer = null;
    }

    function queueAutosave() {
        cancelAutosave();
        autosaveTimer = setTimeout(() => submitSaveDraft(false), EDITOR_CONFIG.AUTOSAVE_DELAY_MS);
    }

    watch([title, html, publishForm], () => {
        if (disposed || hydrating || !editable.value) return;
        editSequence++;
        if (revisionMode) {
            hasUnsavedChanges.value = title.value !== original.title || html.value !== original.editorHtml
                || publishForm.value.abstractText !== original.summary;
            return;
        }
        hasUnsavedChanges.value = isSaving.value || hasContent.value;
        if (!hasUnsavedChanges.value) return cancelAutosave();
        if (!isSaving.value) {
            saveState.value = SAVE_STATE_ENUM.DIRTY;
            queueAutosave();
        }
    }, { deep: true, flush: 'sync' });

    function recordSave(result, savedTitle, leaving = false) {
        articleStatus.value = result.status;
        lastSavedAt = result.updatedAt ?? null;
        lastSavedTitle = savedTitle;
        currentVersionNo.value = result.currentVersionNo ?? null;
        article.versionNo = currentVersionNo.value;
        article.saved = { title: savedTitle, status: result.status, versionNo: currentVersionNo.value, leaving };
    }

    async function renameTitle(nextTitle) {
        if (disposed || revisionMode || !articleId.value || !editable.value) throw new Error('这篇文章暂时无法改名');
        if (isSaving.value) throw new Error('文章正在保存，请稍后重试');
        if (nextTitle === lastSavedTitle) {
            title.value = nextTitle;
            return;
        }
        cancelAutosave();
        isSaving.value = true;
        try {
            const result = await renameArticle({
                articleId: articleId.value, title: nextTitle, originalTitle: lastSavedTitle,
                currentVersionNo: currentVersionNo.value ?? 0
            });
            if (disposed) return;
            // A title-only save advances the server version without replacing local body edits or undo history.
            recordSave(result, nextTitle);
            hydrating = true;
            title.value = nextTitle;
            cacheChanges();
        } finally {
            hydrating = false;
            isSaving.value = false;
            if (!disposed && hasUnsavedChanges.value) queueAutosave();
        }
    }

    async function submitArticle(publish, showMessage, { leaving = false } = {}) {
        if (disposed || revisionMode || !editable.value || isSaving.value) return false;
        if (!hasContent.value) {
            if (showMessage) notify.warning('请先填写标题、摘要或正文');
            return false;
        }
        cancelAutosave();
        if (!publish && !hasUnsavedChanges.value) {
            if (showMessage) notify.success('草稿已保存');
            return true;
        }

        const sequence = editSequence;
        const payload = buildCurrentPayload();
        isSaving.value = true;
        publishing.value = publish;
        saveState.value = SAVE_STATE_ENUM.SAVING;
        cacheChanges();
        try {
            const result = await (publish ? publishArticle(payload) : saveDraftArticle(payload));
            if (disposed) return false;
            const id = Number(result?.articleId);
            const allowedStatuses = publish ? [PENDING_REVIEW, PUBLISHED] : [DRAFT, UNPUBLISHED];
            if (!Number.isSafeInteger(id) || id < 1 || (payload.id && id !== Number(payload.id))
                || !allowedStatuses.includes(result.status)) {
                throw new Error('没有收到当前稿件的保存结果');
            }
            articleId.value = id;
            recordSave(result, payload.title, leaving && sequence === editSequence);
            if (sequence !== editSequence) {
                // Changes typed during a save must use the returned id and version, even for a new draft.
                cacheChanges();
                saveState.value = SAVE_STATE_ENUM.DIRTY;
                queueAutosave();
                return false;
            }
            clearDraft(userId.value, id);
            hasUnsavedChanges.value = false;
            saveState.value = SAVE_STATE_ENUM.SAVED;
            if (showMessage) notify.success(publish ? statusText.value : '草稿已保存');
            return true;
        } catch (error) {
            if (disposed) return false;
            saveState.value = hasUnsavedChanges.value ? SAVE_STATE_ENUM.ERROR : SAVE_STATE_ENUM.SAVED;
            cacheChanges();
            notify.error(error?.message || (publish ? '发布失败，请重试' : '保存失败，请重试'));
            return false;
        } finally {
            publishing.value = false;
            isSaving.value = false;
        }
    }

    const submitSaveDraft = (showMessage = false) => submitArticle(false, showMessage);

    function readyToPublish() {
        if (!editable.value || revisionMode) return false;
        const issue = isSaving.value ? '草稿正在保存，请稍后发布'
            : !title.value.trim() ? '请输入标题'
            : editor.value.isEmpty ? '请输入正文' : '';
        if (issue) notify.warning(issue);
        return !issue;
    }

    function openPublishDialog() {
        if (readyToPublish()) publishDialogVisible.value = true;
    }

    function confirmPublish() {
        if (!readyToPublish() || summaryGenerating.value) return false;
        if (!publishForm.value.authorTags.length) return notify.warning('请至少填写一个作者标签');
        if (!publishForm.value.articleType) return notify.warning('请选择文章类型');
        publishDialogVisible.value = false;
        return submitArticle(true, true);
    }

    async function sendModerationRevision(reason) {
        if (disposed || !revisionMode || !original || !editable.value) return false;
        revisionSubmitError.value = '';
        const revisionTitle = title.value.trim();
        const summary = publishForm.value.abstractText.trim();
        const body = buildArticleBody(html.value, original);
        if (!revisionTitle || revisionTitle.length > 48 || summary.length > 255 || !body.content.trim()
            || editor.value.isEmpty || body.content.length > 1_000_000) {
            revisionSubmitError.value = '请填写标题和正文，并检查摘要与正文长度。';
            return false;
        }
        if (!reason?.trim() || reason.trim().length > 500) {
            revisionSubmitError.value = '请填写修改说明，最多 500 字。';
            return false;
        }
        isSaving.value = true;
        try {
            await submitModerationRevision(articleId.value, moderationId, {
                title: revisionTitle, summary, ...body, reason: reason.trim()
            });
            if (disposed) return false;
            revisionSubmitted.value = true;
            hasUnsavedChanges.value = false;
            notify.success('修订稿已提交审核');
            return true;
        } catch (error) {
            if (!disposed) revisionSubmitError.value = error?.message || '修订稿提交失败，请重试';
            return false;
        } finally {
            isSaving.value = false;
        }
    }

    let tagSequence = 0;
    async function handleAuthorTagSearch(keyword = '') {
        const sequence = ++tagSequence;
        try {
            const tags = await (keyword.trim() ? searchAuthorTags(keyword.trim(), 20) : getHotAuthorTags(20));
            if (disposed || sequence !== tagSequence) return;
            setAuthorTagOptions((tags || []).filter(item => item?.name));
            mergeAuthorTagOptions(publishForm.value.authorTags);
        } catch {
            if (!disposed && sequence === tagSequence) notify.warning('标签加载失败，可手动填写');
        }
    }

    async function handleExtractSummary() {
        if (disposed || !editable.value || summaryGenerating.value) return;
        const content = extractTextSummarySource(html.value);
        if (!content) return notify.warning('请先输入正文内容');
        const sequence = editSequence;
        summaryGenerating.value = true;
        try {
            const result = await extractArticleSummary({ title: title.value, content });
            if (disposed || !editable.value || editSequence !== sequence) return;
            if (!result?.summary) return notify.warning('未提取到可用摘要，请手动补充');
            publishForm.value.abstractText = result.summary;
            notify.success('AI 摘要已提取');
        } catch {
            if (!disposed) notify.error('AI 摘要提取失败，请稍后重试');
        } finally {
            summaryGenerating.value = false;
        }
    }

    function handleBeforeUnload(event) {
        if (!hasUnsavedChanges.value && !isSaving.value) return;
        cacheChanges();
        event.preventDefault();
        event.returnValue = '';
    }

    async function confirmNavigation() {
        if (isSaving.value) {
            notify.warning('正在保存，请稍后再切换');
            return false;
        }
        if (!hasUnsavedChanges.value) return true;
        if (revisionMode) {
            const discard = await confirmAction('当前修订尚未送审。确定放弃并离开吗？', '放弃修订', {
                confirmButtonText: '放弃并离开', cancelButtonText: '继续编辑', type: 'warning'
            }).then(() => true, () => false);
            if (discard && !disposed) hasUnsavedChanges.value = false;
            return discard;
        }
        const resumeAutosave = autosaveTimer != null;
        cancelAutosave();
        const action = await confirmAction('您有未保存的修改，是否保存草稿？', '提示', {
            confirmButtonText: '保存并离开', cancelButtonText: '直接离开',
            type: 'warning', distinguishCancelAndClose: true
        }).catch(action => action);
        if (disposed) return false;
        if (action === 'confirm') return submitArticle(false, false, { leaving: true });
        if (action === 'cancel') {
            if (articleId.value) clearDraft(userId.value, articleId.value);
            hasUnsavedChanges.value = false;
            return true;
        }
        if (resumeAutosave) queueAutosave();
        return false;
    }

    onMounted(() => {
        window.addEventListener('beforeunload', handleBeforeUnload);
        if (revisionMode || articleId.value) void loadArticle();
        else if (seed?.content) previewSeed();
    });

    onBeforeUnmount(() => {
        disposed = true;
        cancelAutosave();
        window.removeEventListener('beforeunload', handleBeforeUnload);
    });

    return {
        title, html, wordCount, editor, spellcheckEnabled, toggleSpellcheck, articleId, articleStatus, currentVersionNo,
        articleLoading, articleLoadError, loadArticle, isSaving, hasUnsavedChanges, saveState, statusText,
        publishDialogVisible, publishForm, authorTagOptions, publishing, published, summaryGenerating,
        setAuthorTags, handleAuthorTagSearch, handleCoverUpload, beforeCoverUpload, handleExtractSummary,
        submitSaveDraft, renameTitle, openPublishDialog, confirmPublish, unpublishForEditing, confirmNavigation,
        revisionLoading, revisionLoadError, revisionSubmitError, loadModerationRevision: loadArticle, sendModerationRevision
    };
}
