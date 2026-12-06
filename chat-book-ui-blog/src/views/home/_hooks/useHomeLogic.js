import { ref, watch } from 'vue';
import { getFilteredArticles, getHotPage, getLatestArticles, getSystemRecommendPage, getUserCollectPage } from '@/views/article/_domain/article.js';

export const articlePageSize = 15;

const homePageLoaders = {
    latest: getLatestArticles,
    hot: getHotPage,
    recommend: getSystemRecommendPage
};

export function useHomeLogic(filters) {
    const posts = ref([]);
    const total = ref(0);
    const recommendationId = ref(null);
    const followReasons = ref({});
    const followedTopics = ref({});
    const loading = ref(false);
    const failed = ref(false);
    const retryCount = ref(0);

    watch([filters, retryCount], async ([{ page, sort, criteria, valid, favorites }], _, onCleanup) => {
        posts.value = [];
        total.value = 0;
        recommendationId.value = null;
        followReasons.value = {};
        followedTopics.value = {};
        failed.value = false;
        loading.value = valid;
        if (!valid) return;

        let current = true;
        onCleanup(() => { current = false; });

        try {
            let result;
            if (favorites) {
                result = await getUserCollectPage(page, articlePageSize);
            } else if (Object.keys(criteria).length) {
                result = await getFilteredArticles({ pageNo: page, pageSize: articlePageSize, ...criteria });
            } else {
                result = await homePageLoaders[sort](page, articlePageSize);
            }

            if (!current) return;
            if (!Array.isArray(result?.list)) {
                throw new Error('Invalid article page');
            }
            posts.value = result.list;
            total.value = result.total ?? result.list.length;
            if (sort === 'recommend' && !favorites && !Object.keys(criteria).length) {
                recommendationId.value = result.recommendationId ?? null;
                followReasons.value = result.followReasons ?? {};
                followedTopics.value = result.followedTopics ?? {};
            }
        } catch {
            if (current) failed.value = true;
        } finally {
            if (current) loading.value = false;
        }
    }, { immediate: true });

    return { posts, total, loading, failed, recommendationId, followReasons, followedTopics, retry: () => { retryCount.value++; } };
}
