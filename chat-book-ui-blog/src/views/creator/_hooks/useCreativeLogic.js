import { ref, watch } from 'vue';
import { notify, confirmAction } from '@/utils/feedback.js';
import { getManagedArticlePage, deleteArticle, unpublishArticle, republishArticle } from '@/views/article/_domain/article.js';

const actions = {
    unpublish: {
        title: '确认撤回', message: () => '停止公开展示这篇文章？', confirm: '撤回文章',
        request: unpublishArticle, success: '文章已撤回'
    },
    republish: {
        title: '确认重新发布', message: () => '将这篇文章重新提交发布审核？', confirm: '提交审核',
        request: republishArticle, success: '文章已提交审核'
    },
    delete: {
        title: '删除确认', message: article => `确定要删除文章“${article.title || '无标题'}”吗？`, confirm: '确定删除',
        request: deleteArticle, success: '文章删除成功'
    }
};

export function useCreativeLogic(onPublishedChange) {
    const articles = ref([]);
    const totalArticles = ref(0);
    const pageSize = 10;
    const currentPage = ref(1);
    const status = ref();
    const loading = ref(true);
    const failed = ref(false);
    const pending = ref(false);
    let lastRequest = 0;

    async function fetchArticles() {
        const request = ++lastRequest;
        if (status.value === 0) return; // DraftBox owns the draft list and its pagination.
        loading.value = true;
        failed.value = false;
        try {
            const response = await getManagedArticlePage(currentPage.value, pageSize, status.value);
            if (request !== lastRequest) return;
            if (!Array.isArray(response?.list)) throw new Error('Invalid article page');
            articles.value = response.list;
            totalArticles.value = Number(response.total ?? response.list.length);
            const lastPage = Math.max(1, Math.ceil(totalArticles.value / pageSize));
            if (currentPage.value > lastPage) {
                currentPage.value = lastPage;
                await fetchArticles();
            }
        } catch {
            if (request === lastRequest) failed.value = true;
        } finally {
            if (request === lastRequest) loading.value = false;
        }
    }

    watch(status, () => {
        currentPage.value = 1;
        fetchArticles();
    }, { immediate: true });

    function handlePageChange(page) {
        currentPage.value = page;
        fetchArticles();
    }

    async function manageArticle(command, article) {
        const action = actions[command];
        if (pending.value || !action) return;
        try {
            await confirmAction(action.message(article), action.title, {
                confirmButtonText: action.confirm, cancelButtonText: '取消', type: 'warning'
            });
        } catch {
            return;
        }
        pending.value = true;
        try {
            await action.request(article.id);
            notify.success(action.success);
            if (article.status === 2) onPublishedChange();
            await fetchArticles();
        } catch (error) {
            notify.error(error?.message || '文章操作失败，请重试');
        } finally {
            pending.value = false;
        }
    }

    return {
        articles, totalArticles, pageSize, currentPage, status, loading, failed, pending,
        fetchArticles, handlePageChange, manageArticle
    };
}
