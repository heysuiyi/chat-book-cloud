import { computed, ref, unref, watch } from 'vue';
import { flattenCommentChildren, getByArticleId, saveReview } from '@/views/article/_domain/interaction.js';
import { checkLogin } from '@/utils/http.js';

export function useSidebarComment(articleIdRef) {
    const mainCommentContent = ref('');
    const replyContent = ref('');
    const activeReplyId = ref(null);
    const comments = ref([]);
    const loading = ref(true);
    const loadError = ref(false);
    const submitting = ref(null);
    const submissionError = ref(null);
    const message = ref('');
    let requestId = 0;
    let articleContext = 0;

    const totalComments = computed(() => comments.value.reduce((total, item) => total + 1 + item.children.length, 0));

    async function loadComments() {
        const articleId = unref(articleIdRef);
        const request = ++requestId;
        loading.value = true;
        loadError.value = false;
        try {
            const result = articleId ? await getByArticleId(articleId) : [];
            if (request !== requestId) return;
            if (!Array.isArray(result)) throw new Error('Invalid comment list');
            const expanded = new Map(comments.value.map(item => [item.id, item.expanded]));
            comments.value = result.map(item => ({
                ...item,
                expanded: expanded.get(item.id) ?? false,
                children: flattenCommentChildren(item.children, item.username)
            }));
        } catch {
            if (request === requestId) loadError.value = true;
        } finally {
            if (request === requestId) loading.value = false;
        }
    }

    function setReply(id) {
        if (submitting.value !== null) return;
        if (submissionError.value?.parentId) submissionError.value = null;
        activeReplyId.value = id;
        replyContent.value = '';
    }

    async function submitComment(parentId) {
        const draft = parentId === 0 ? mainCommentContent : replyContent;
        const content = draft.value.trim();
        if (submitting.value !== null || !content || !checkLogin()) return false;
        const articleId = unref(articleIdRef);
        const context = articleContext;
        submitting.value = parentId;
        submissionError.value = null;
        message.value = '';
        try {
            await saveReview({ articleId, parentId, content });
            if (articleContext !== context) return false;
            draft.value = '';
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

    watch(() => unref(articleIdRef), () => {
        articleContext++;
        comments.value = [];
        mainCommentContent.value = '';
        replyContent.value = '';
        activeReplyId.value = null;
        submitting.value = null;
        submissionError.value = null;
        message.value = '';
        void loadComments();
    }, { immediate: true, flush: 'sync' });

    return {
        mainCommentContent, replyContent, activeReplyId, comments, totalComments, loading,
        loadError, submitting, submissionError, message, loadComments, setReply, submitComment
    };
}
