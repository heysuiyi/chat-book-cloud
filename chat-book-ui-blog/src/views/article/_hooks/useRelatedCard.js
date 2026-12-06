import { ref, watch } from 'vue';
import { getRelatedPage } from "@/views/article/_domain/article.js";

export function useRelatedCard(articleIdRef) {
    const relatedArticles = ref([]);
    const recommendationId = ref(null);

    watch(articleIdRef, async (articleId, _, onCleanup) => {
        relatedArticles.value = [];
        recommendationId.value = null;
        if (!articleId) return;

        let current = true;
        onCleanup(() => { current = false; });
        try {
            const response = await getRelatedPage(articleId, 1, 10);
            if (!current) return;
            relatedArticles.value = response?.list ?? response?.records ?? [];
            recommendationId.value = response?.recommendationId ?? null;
        } catch (error) {
            if (current) console.error('Failed to fetch related articles:', error);
        }
    }, { immediate: true });

    return { relatedArticles, recommendationId };
}
