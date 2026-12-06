import { computed, ref } from 'vue';
import { getFollowCounts, getUserBySelf } from '@/views/user/_domain/user.js';
import { getCreatorDashboard, getUserArticlePage } from '@/views/article/_domain/article.js';

export function useProfileLogic() {
  const user = ref({});
  const posts = ref([]);
  const loading = ref(true);
  const articleCount = ref(null);
  const articleTotals = ref({});
  const followCounts = ref({});
  let followCountsRequest = 0;
  const statistics = computed(() => ({
    articleCount: articleCount.value ?? articleTotals.value.articleCount,
    praiseCount: articleTotals.value.praiseCount,
    viewCount: articleTotals.value.viewCount,
    fansCount: followCounts.value.fansCount,
    followCount: followCounts.value.followCount
  }));

  const fetchUserData = async () => {
    try {
      const res = await getUserBySelf();
      if (res) {
        user.value = res;
      }
    } catch (error) {
      console.error('获取用户信息失败', error);
    }
  };

  const fetchUserPosts = async () => {
    loading.value = true;
    try {
      const res = await getUserArticlePage(1, 10);
      if (res && res.list) {
        posts.value = res.list;
        articleCount.value = res.total ?? null;
      }
    } catch (error) {
      console.error('获取文章失败', error);
    } finally {
      loading.value = false;
    }
  };

  const fetchArticleTotals = async () => {
    try {
      const dashboard = await getCreatorDashboard();
      articleTotals.value = dashboard?.totals ?? {};
    } catch (error) {
      console.error('获取文章统计失败', error);
    }
  };

  const fetchFollowCounts = async () => {
    const request = ++followCountsRequest;
    try {
      const counts = await getFollowCounts();
      if (request === followCountsRequest) followCounts.value = counts ?? {};
    } catch (error) {
      console.error('获取关注统计失败', error);
    }
  };

  return {
    user,
    posts,
    loading,
    statistics,
    fetchFollowCounts,
    loadProfile: () => Promise.all([fetchUserData(), fetchUserPosts(), fetchArticleTotals(), fetchFollowCounts()])
  };
}
