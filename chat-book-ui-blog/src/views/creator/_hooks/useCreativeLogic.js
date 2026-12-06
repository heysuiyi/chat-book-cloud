import { ref, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import { notify, confirmAction } from '@/utils/feedback.js';
import { getManagedArticlePage, deleteArticle, getCreatorDashboard, unpublishArticle, republishArticle } from '@/views/article/_domain/article.js';

export function useCreativeLogic({ withDashboard = true } = {}) {
    const router = useRouter();

    const articles = ref([]);
    const totalArticles = ref(0);
    const pageSize = ref(10);
    const currentPage = ref(1);
    const loading = ref(true);
    const failed = ref(false);
    const dashboard = ref(null);
    const dashboardLoading = ref(true);
    const dashboardFailed = ref(false);
    let dashboardRequest = 0;

    const fetchDashboard = async () => {
        const requestId = ++dashboardRequest;
        dashboardLoading.value = true;
        dashboardFailed.value = false;
        try {
            const response = await getCreatorDashboard();
            if (requestId !== dashboardRequest) return;
            if (!response?.totals || !Array.isArray(response.dailyArticles) || response.dailyArticles.length < 30
                || !Array.isArray(response.topArticles)) {
                throw new Error('Invalid creator dashboard');
            }
            dashboard.value = response;
        } catch {
            if (requestId === dashboardRequest) dashboardFailed.value = true;
        } finally {
            if (requestId === dashboardRequest) dashboardLoading.value = false;
        }
    };

    const fetchArticles = async () => {
        loading.value = true;
        failed.value = false;
        try {
            const response = await getManagedArticlePage(currentPage.value, pageSize.value);
            if (!Array.isArray(response?.list)) {
                throw new Error('Invalid article page');
            }
            articles.value = response.list;
            totalArticles.value = Number(response.total ?? response.list.length);
        } catch {
            failed.value = true;
        } finally {
            loading.value = false;
        }
    };

    const handlePageChange = (newPage) => {
        currentPage.value = newPage;
        fetchArticles();
    };

    const handleEdit = (article) => {
        router.push(`/text/${article.id}`);
    };

    const handleUnpublish = async (article) => {
        try {
            await confirmAction('停止公开展示这篇文章？', '确认撤回', {
                confirmButtonText: '撤回文章', cancelButtonText: '取消', type: 'warning'
            });
        } catch {
            return;
        }
        try {
            await unpublishArticle(article.id);
            notify.success('文章已撤回');
            await Promise.all([fetchArticles(), withDashboard ? fetchDashboard() : undefined]);
        } catch (error) {
            notify.error(error?.message || '文章撤回失败');
        }
    };

    const handleRepublish = async (article) => {
        try {
            await confirmAction('将这篇文章重新提交发布审核？', '确认重新发布', {
                confirmButtonText: '提交审核', cancelButtonText: '取消', type: 'warning'
            });
        } catch {
            return;
        }
        try {
            await republishArticle(article.id);
            notify.success('文章已提交审核');
            await fetchArticles();
        } catch (error) {
            notify.error(error?.message || '提交发布失败');
        }
    };

    const handleDelete = async (article) => {
        try {
            await confirmAction(
                `确定要删除文章“${article.title}”吗？`,
                '删除确认',
                {
                    confirmButtonText: '确定删除',
                    cancelButtonText: '取消',
                    type: 'warning',
                }
            );

            await deleteArticle(article.id);
            notify.success('文章删除成功');
            const lastPage = Math.max(1, Math.ceil((totalArticles.value - 1) / pageSize.value));
            currentPage.value = Math.min(currentPage.value, lastPage);
            fetchArticles();
            if (withDashboard) fetchDashboard();
        } catch (e) {
            // Cancelled deletion
        }
    };

    onMounted(() => {
        fetchArticles();
        if (withDashboard) fetchDashboard();
    });

    return {
        articles,
        totalArticles,
        pageSize,
        currentPage,
        loading,
        failed,
        fetchArticles,
        handlePageChange,
        dashboard,
        dashboardLoading,
        dashboardFailed,
        fetchDashboard,
        handleEdit,
        handleUnpublish,
        handleRepublish,
        handleDelete
    };
}
