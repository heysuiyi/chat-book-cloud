import { ref } from 'vue';
import { getRelatedPage } from "@/views/article/_domain/article.js";

export function useRelatedCard(articleIdRef) {
    const relatedArticles = ref([]);

    const queryRelatedRequest = async () => {
        try {
            const articleId = typeof articleIdRef === 'object' ? articleIdRef.value : articleIdRef;
            if (!articleId) return;
            const response = await getRelatedPage(articleId, 1, 10);
            if (response && response.list) {
                relatedArticles.value = response.list;
            } else if (response && response.records) {
                relatedArticles.value = response.records;
            }
        } catch (error) {
            console.error('Failed to fetch related articles:', error);
        }
    };

    return { relatedArticles, queryRelatedRequest };
}
