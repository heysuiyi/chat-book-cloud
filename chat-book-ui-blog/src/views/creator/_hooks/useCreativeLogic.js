import { ref, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import { notify, confirmAction } from '@/utils/feedback.js';
import { getUserArticlePage, deleteArticle, getCreatorDashboard } from '@/views/article/_domain/article.js';

export function useCreativeLogic() {
    const router = useRouter();

    const articles = ref([]);
    const totalArticles = ref(0);
    const pageSize = ref(10);
    const currentPage = ref(1);
    const loading = ref(false);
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
            const response = await getUserArticlePage(currentPage.value, pageSize.value);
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
            fetchDashboard();
        } catch (e) {
            // Cancelled deletion
        }
    };

    onMounted(() => {
        fetchArticles();
        fetchDashboard();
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
        handleDelete
    };
}

export function useCreativeFormatter() {
    const formatNumber = (num) => {
        if (!num) return 0;
        return num > 9999 ? (num / 10000).toFixed(1) + 'w' : num;
    };

    const formatDate = (dateStr) => {
        if (!dateStr) return '';
        return dateStr.split('T')[0];
    };

    return {
        formatNumber,
        formatDate
    };
}
