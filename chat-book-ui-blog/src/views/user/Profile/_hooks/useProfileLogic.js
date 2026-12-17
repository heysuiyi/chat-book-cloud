import { computed, ref } from 'vue';
import { getFollowCounts, getUserBySelf } from '@/views/user/_domain/user.js';
import { getCreatorDashboard, getUserArticlePage } from '@/views/article/_domain/article.js';

export function useProfileLogic() {
    const user = ref({});
    const profileFailed = ref(false);
    const posts = ref([]);
    const loading = ref(true);
    const postsFailed = ref(false);
    const articleCount = ref(null);
    const dashboard = ref(null);
    const dashboardLoading = ref(true);
    const dashboardFailed = ref(false);
    const followCounts = ref({});
    let postsRequest = 0;
    let dashboardRequest = 0;
    let followCountsRequest = 0;

    const statistics = computed(() => ({
        articleCount: dashboard.value?.totals.articleCount ?? articleCount.value,
        praiseCount: dashboard.value?.totals.praiseCount,
        viewCount: dashboard.value?.totals.viewCount,
        fansCount: followCounts.value.fansCount,
        followCount: followCounts.value.followCount
    }));

    async function fetchUserData() {
        profileFailed.value = false;
        try {
            const profile = await getUserBySelf();
            if (!profile) throw new Error('Missing user profile');
            user.value = profile;
        } catch {
            profileFailed.value = true;
        }
    }

    async function fetchUserPosts() {
        const request = ++postsRequest;
        loading.value = true;
        postsFailed.value = false;
        try {
            const page = await getUserArticlePage(1, 3);
            if (request !== postsRequest) return;
            if (!Array.isArray(page?.list)) throw new Error('Invalid article page');
            posts.value = page.list;
            articleCount.value = page.total ?? null;
        } catch {
            if (request === postsRequest) {
                posts.value = [];
                articleCount.value = null;
                postsFailed.value = true;
            }
        } finally {
            if (request === postsRequest) loading.value = false;
        }
    }

    async function fetchDashboard() {
        const request = ++dashboardRequest;
        dashboardLoading.value = true;
        dashboardFailed.value = false;
        try {
            const result = await getCreatorDashboard();
            if (request !== dashboardRequest) return;
            dashboard.value = result?.totals ? result : null;
            dashboardFailed.value = !dashboard.value || !Array.isArray(result.dailyArticles)
                || result.dailyArticles.length < 30 || !Array.isArray(result.topArticles);
        } catch {
            if (request === dashboardRequest) {
                dashboard.value = null;
                dashboardFailed.value = true;
            }
        } finally {
            if (request === dashboardRequest) dashboardLoading.value = false;
        }
    }

    async function fetchFollowCounts() {
        const request = ++followCountsRequest;
        try {
            const counts = await getFollowCounts();
            if (request === followCountsRequest) followCounts.value = counts ?? {};
        } catch {
            if (request === followCountsRequest) followCounts.value = {};
        }
    }

    const refreshPublished = () => Promise.all([fetchUserPosts(), fetchDashboard()]);
    const loadProfile = () => Promise.all([fetchUserData(), refreshPublished(), fetchFollowCounts()]);

    return {
        user, profileFailed, fetchUserData, statistics, fetchFollowCounts, loadProfile,
        posts, loading, postsFailed, fetchUserPosts, refreshPublished,
        dashboard, dashboardLoading, dashboardFailed, fetchDashboard
    };
}
