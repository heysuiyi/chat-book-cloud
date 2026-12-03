import { ref } from 'vue';
import { getUserArticlePage } from "@/views/article/_domain/article.js";

export function useContentLogic() {
    const articles = ref([]);
    const loading = ref(false);
    const failed = ref(false);
    const noMoreArticles = ref(false);
    const currentPage = ref(1);
    const pageSize = ref(10);

    const fetchArticles = async () => {
        if (loading.value || noMoreArticles.value) return;
        loading.value = true;
        failed.value = false;
        try {
            const response = await getUserArticlePage(currentPage.value, pageSize.value);
            if (!Array.isArray(response?.list)) {
                throw new Error('Invalid article page');
            }
            articles.value = [...articles.value, ...response.list];
            noMoreArticles.value = response.list.length < pageSize.value
                || (response.total != null && articles.value.length >= Number(response.total));
            currentPage.value++;
        } catch {
            failed.value = true;
        } finally {
            loading.value = false;
        }
    };

    return {
        articles,
        loading,
        failed,
        noMoreArticles,
        fetchArticles
    };
}
