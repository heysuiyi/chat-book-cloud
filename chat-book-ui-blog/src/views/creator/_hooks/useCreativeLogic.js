import { ref, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { getUserArticlePage, deleteArticle } from '@/views/article/_domain/article.js';

export function useCreativeLogic() {
    const router = useRouter();

    const articles = ref([]);
    const totalArticles = ref(0);
    const pageSize = ref(10);
    const currentPage = ref(1);
    const loading = ref(false);
    const failed = ref(false);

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

    const handleOpenAgent = () => {
        router.push('/creative/agent');
    };

    const handleEdit = (article) => {
        router.push(`/text/${article.id}`);
    };

    const handleDelete = async (article) => {
        try {
            await ElMessageBox.confirm(
                `确定要删除文章“${article.title}”吗？`,
                '删除确认',
                {
                    confirmButtonText: '确定删除',
                    cancelButtonText: '取消',
                    type: 'warning',
                }
            );

            await deleteArticle(article.id);
            ElMessage.success('文章删除成功');
            fetchArticles();
        } catch (e) {
            // Cancelled deletion
        }
    };

    onMounted(() => {
        fetchArticles();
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
        handleOpenAgent,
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
