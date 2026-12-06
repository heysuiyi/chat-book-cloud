import { computed, ref, unref, watch } from 'vue';
import { flattenCommentChildren, getByArticleId, retryReading, saveReview } from '@/views/article/_domain/interaction.js';
import { checkLogin } from '@/utils/http.js';

export function useSidebarComment(articleIdRef) {
    const mainCommentContent = ref('');
    const replyContent = ref('');
    const activeReplyId = ref(null);
    const mainMention = ref(false);
    const replyMention = ref(false);
    const comments = ref([]);
    const loading = ref(true);
    const loadError = ref(false);
    const submitting = ref(null);
    const submissionError = ref(null);
    const message = ref('');
    const retrying = ref(null);
    const retryError = ref(null);
    let requestId = 0;
    let articleContext = 0;

    const totalComments = computed(() => comments.value.reduce((total, item) => total + 1 + item.children.length, 0));

    const awaitingAnswer = computed(() => comments.value.some(thread => [thread, ...thread.children]
        .some(comment => ['PENDING', 'RUNNING'].includes(comment.aiStatus))));

    async function loadComments({ quiet = false } = {}) {
        const articleId = unref(articleIdRef);
        if (quiet && loading.value) return;
        const request = ++requestId;
        loading.value = !quiet;
        if (!quiet) loadError.value = false;
        try {
            const result = articleId ? await getByArticleId(articleId) : [];
            if (request !== requestId) return;
            if (!Array.isArray(result)) throw new Error('Invalid comment list');
            loadError.value = false;
            const previous = new Map(comments.value.map(item => [item.id, item]));
            comments.value = result.map(item => ({
                ...item,
                expanded: previous.get(item.id)?.expanded || Boolean(
                    ['PENDING', 'RUNNING'].includes(previous.get(item.id)?.aiStatus)
                    && item.aiStatus === 'COMPLETED'
                ),
                children: flattenCommentChildren(item.children, item.username)
            }));
        } catch {
            if (request === requestId && !quiet) loadError.value = true;
        } finally {
            if (request === requestId) loading.value = false;
        }
    }

    function setReply(id) {
        if (submitting.value !== null) return;
        if (submissionError.value?.parentId) submissionError.value = null;
        activeReplyId.value = id;
        replyContent.value = '';
        replyMention.value = false;
    }

    async function submitComment(parentId) {
        const draft = parentId === 0 ? mainCommentContent : replyContent;
        const mention = parentId === 0 ? mainMention : replyMention;
        const content = draft.value.trim();
        if (submitting.value !== null || !content || !checkLogin()) return false;
        const articleId = unref(articleIdRef);
        const context = articleContext;
        submitting.value = parentId;
        submissionError.value = null;
        message.value = '';
        try {
            await saveReview({ articleId, parentId, content, ...(mention.value ? { mention: 'AI' } : {}) });
            if (articleContext !== context) return false;
            draft.value = '';
            mention.value = false;
            if (parentId !== 0) activeReplyId.value = null;
            message.value = parentId === 0 ? '评论已发布。' : '回复已发布。';
            await loadComments();
            return articleContext === context;
        } catch (error) {
            if (articleContext === context) {
                submissionError.value = { parentId, text: error?.message || '发布失败，请重试。' };
            }
            return false;
        } finally {
            if (articleContext === context) submitting.value = null;
        }
    }

    async function retryAnswer(id) {
        if (retrying.value !== null || !checkLogin()) return;
        const context = articleContext;
        retrying.value = id;
        retryError.value = null;
        try {
            await retryReading(id);
            if (articleContext !== context) return;
            await loadComments();
        } catch (error) {
            if (articleContext === context) retryError.value = { id, text: error?.message || '重试失败，请稍后再试。' };
        } finally {
            if (articleContext === context) retrying.value = null;
        }
    }

    watch([awaitingAnswer, () => unref(articleIdRef)], ([pending], _, onCleanup) => {
        if (!pending) return;
        let timer;
        let active = true;
        async function poll() {
            await loadComments({ quiet: true });
            if (active) timer = setTimeout(poll, 4000);
        }
        timer = setTimeout(poll, 4000);
        onCleanup(() => {
            active = false;
            clearTimeout(timer);
        });
    });

    watch(() => unref(articleIdRef), () => {
        articleContext++;
        comments.value = [];
        mainCommentContent.value = '';
        replyContent.value = '';
        mainMention.value = false;
        replyMention.value = false;
        retrying.value = null;
        retryError.value = null;
        activeReplyId.value = null;
        submitting.value = null;
        submissionError.value = null;
        message.value = '';
        void loadComments();
    }, { immediate: true, flush: 'sync' });

    return {
        mainCommentContent, replyContent, activeReplyId, comments, totalComments, loading,
        loadError, submitting, submissionError, message, loadComments, setReply, submitComment,
        mainMention, replyMention, retrying, retryError, retryAnswer
    };
}
