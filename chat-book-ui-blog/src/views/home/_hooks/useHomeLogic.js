import { ref, watch } from 'vue';
import { getFilteredArticles, getHotPage, getLatestArticles } from '@/views/article/_domain/article.js';

export const articlePageSize = 15;

export function useHomeLogic(filters) {
    const posts = ref([]);
    const total = ref(0);
    const loading = ref(false);
    const failed = ref(false);
    const retryCount = ref(0);

    watch([filters, retryCount], async ([{ page, sort, criteria, valid }], _, onCleanup) => {
        posts.value = [];
        total.value = 0;
        failed.value = false;
        loading.value = valid;
        if (!valid) return;

        let current = true;
        onCleanup(() => { current = false; });

        try {
            const result = Object.keys(criteria).length
                ? await getFilteredArticles({ pageNo: page, pageSize: articlePageSize, ...criteria })
                : await (sort === 'hot' ? getHotPage : getLatestArticles)(page, articlePageSize);

            if (!current) return;
            if (!Array.isArray(result?.list)) {
                throw new Error('Invalid article page');
            }
            posts.value = result.list;
            total.value = result.total ?? result.list.length;
        } catch {
            if (current) failed.value = true;
        } finally {
            if (current) loading.value = false;
        }
    }, { immediate: true });

    return { posts, total, loading, failed, retry: () => { retryCount.value++; } };
}
