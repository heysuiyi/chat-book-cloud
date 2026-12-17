<template>
    <div class="c-user-page c-user-profile">
        <ProfileToolbar :user-id="userId" @edit="dialog = 'edit'" />

        <div class="c-user-page__container c-user-profile__container">
            <header class="profile-identity">
                <UiRequestState v-if="profileFailed" state="error" message="个人资料加载失败" @retry="fetchUserData" />
                <template v-else>
                    <UiAvatar :size="104" :src="user.photo" aria-hidden="true">
                        {{ user.username?.slice(0, 1) || '我' }}
                    </UiAvatar>
                    <h1>{{ user.username || '我的主页' }}</h1>
                    <span v-if="userId" class="profile-identity__id">ID {{ userId }}</span>
                    <p v-if="user.profile?.trim()" class="profile-identity__bio">{{ user.profile }}</p>
                </template>
                <ProfileMetrics :statistics="statistics" interactive @show-list="openFollowList" />
            </header>

            <UiTabs v-model="activeTab" :tabs="tabs" class="profile-tabs">
                <template #actions>
                    <RouterLink class="profile-write" :to="{ name: 'AgentStudio' }" aria-label="AI 共创" title="AI 共创">
                        <Sparkles aria-hidden="true" /><span>AI 共创</span>
                    </RouterLink>
                </template>
                <template #overview>
                    <section class="profile-works" aria-labelledby="profile-works-title">
                        <header>
                            <h2 id="profile-works-title">近期作品</h2>
                            <RouterLink class="profile-more" :to="{ name: 'Profile', query: { tab: 'articles' } }">
                                管理文章 <ArrowRight aria-hidden="true" />
                            </RouterLink>
                        </header>
                        <UiRequestState v-if="loading" state="loading" message="正在加载作品…" />
                        <UiRequestState v-else-if="postsFailed" state="error" message="作品加载失败" @retry="fetchUserPosts" />
                        <ul v-else-if="posts.length" class="activity-list" aria-label="近期作品">
                            <ArticleListCard v-for="post in posts" :key="post.id" :post="post" heading="h3">
                                <template #meta>
                                    <time v-if="post.createTime" :datetime="post.createTime.slice(0, 10)">{{ post.createTime.slice(0, 10) }}</time>
                                </template>
                            </ArticleListCard>
                        </ul>
                        <div v-else class="profile-works__empty">
                            <span aria-hidden="true"><FileText /></span>
                            <p role="status">还没有发布作品</p>
                            <RouterLink class="profile-write" :to="{ name: 'AgentStudio', query: { articleId: 'new' } }">写第一篇文章 <ArrowRight aria-hidden="true" /></RouterLink>
                        </div>
                    </section>
                    <ProfileActivity v-if="activeTab === 'overview' && !dashboardLoading && !dashboardFailed"
                        :days="dashboard.dailyArticles" />
                </template>
                <template #articles>
                    <Content v-if="visitedTabs.has('articles')" @published-change="refreshPublished" />
                </template>
                <template #statistics>
                    <Creative v-if="activeTab === 'statistics' && !dashboardLoading && !dashboardFailed" :dashboard="dashboard" />
                </template>
                <template #favorites>
                    <UiRequestState v-if="favoritesLoading" state="loading" message="正在加载收藏…" />
                    <UiRequestState v-else-if="favoritesFailed" state="error" message="收藏加载失败" @retry="retryFavorites" />
                    <UiRequestState v-else-if="!favorites.length" message="还没有收藏文章" />
                    <ul v-else class="activity-list" aria-label="我的收藏">
                        <ArticleListCard v-for="post in favorites" :key="post.id" :post="post" />
                    </ul>
                    <UiPagination v-if="!favoritesLoading && !favoritesFailed" v-model:current-page="favoritesPage"
                        class="activity-page-control" label="收藏分页" :total="favoritesTotal" :page-size="articlePageSize" />
                </template>
                <template #history>
                    <UserHistory v-if="visitedTabs.has('history')" embedded />
                </template>
            </UiTabs>
            <template v-if="activeTab === 'overview' || activeTab === 'statistics'">
                <UiRequestState v-if="dashboardLoading" state="loading" message="正在加载创作数据…" />
                <UiRequestState v-else-if="dashboardFailed" state="error" message="创作数据暂不可用" @retry="fetchDashboard" />
            </template>

            <nav class="profile-preferences" aria-label="阅读偏好">
                <button type="button" aria-haspopup="dialog" @click="dialog = 'topics'">主题关注</button>
                <button type="button" aria-haspopup="dialog" @click="dialog = 'feedback'">推荐反馈</button>
                <label>主题
                    <select :value="siteTheme" @change="setSiteTheme($event.target.value)">
                        <option v-for="option in themeOptions" :key="option.id" :value="option.id">{{ option.name }}</option>
                    </select>
                </label>
            </nav>
        </div>

        <UiOverlay v-if="dialog" :model-value="true" class="profile-settings" :title="dialogTitles[dialog]"
            :width="dialog === 'edit' ? '460px' : '560px'" :dismissible="!editor?.busy" @update:model-value="dialog = null">
            <template v-if="dialog === 'edit'">
                <UiRequestState v-if="profileFailed" state="error" message="个人资料加载失败" @retry="fetchUserData" />
                <UiRequestState v-else-if="!userId" state="loading" message="正在加载资料…" />
                <UserProfileEdit v-else ref="editor" :user="user" @cancel="dialog = null" @saved="applyProfile" />
            </template>
            <ReaderTopicSettings v-else-if="dialog === 'topics'" />
            <ReaderRecommendationFeedback v-else-if="dialog === 'feedback'" />
        </UiOverlay>

        <ProfileFollowDialog v-model="followDialogOpen" v-model:active="activeFollowList"
            :fans-count="statistics.fansCount" :follow-count="statistics.followCount" @changed="fetchFollowCounts" />
    </div>
</template>

<script setup>
import { computed, inject, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import UiTabs from '@/components/ui/UiTabs.vue';
import { ArrowRight, FileText, Sparkles } from '@/components/ui/icons.js';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import Content from '@/views/article/Content.vue';
import Creative from '@/views/creator/Creative.vue';
import { useSiteTheme } from '@/composables/useSiteTheme.js';
import { articlePageSize, useHomeLogic } from '@/views/home/_hooks/useHomeLogic.js';
import { useProfileLogic } from './Profile/_hooks/useProfileLogic.js';
import UserHistory from './UserHistory.vue';
import UserProfileEdit from './UserProfileEdit.vue';
import ReaderTopicSettings from './ReaderTopicSettings.vue';
import ReaderRecommendationFeedback from './ReaderRecommendationFeedback.vue';
import ProfileActivity from './components/ProfileActivity.vue';
import ProfileFollowDialog from './components/ProfileFollowDialog.vue';
import ProfileMetrics from './components/ProfileMetrics.vue';
import ProfileToolbar from './components/ProfileToolbar.vue';

const {
    user, profileFailed, fetchUserData, statistics, fetchFollowCounts, loadProfile,
    posts, loading, postsFailed, fetchUserPosts, refreshPublished,
    dashboard, dashboardLoading, dashboardFailed, fetchDashboard
} = useProfileLogic();
const userId = computed(() => user.value.userId);
const { siteTheme, themeOptions, setSiteTheme } = useSiteTheme();
const route = useRoute();
const router = useRouter();
const updateAccountProfile = inject('updateWorkspaceAccountProfile', null);
const editor = ref(null);
const dialogTitles = { edit: '编辑资料', topics: '主题关注', feedback: '推荐反馈' };
const dialog = ref(null);

function applyProfile(changes) {
    user.value = { ...user.value, ...changes };
    updateAccountProfile?.(user.value);
    dialog.value = null;
}

const tabs = [
    { name: 'overview', label: '主页' },
    { name: 'articles', label: '我的文章' },
    { name: 'statistics', label: '数据统计' },
    { name: 'favorites', label: '我的收藏' },
    { name: 'history', label: '浏览历史' }
];
const activeTab = computed({
    get: () => tabs.find(tab => tab.name === route.query.tab)?.name ?? 'overview',
    set: tab => router.replace({ query: { ...route.query, tab: tab === 'overview' ? undefined : tab } })
});
const visitedTabs = reactive(new Set());
watch(activeTab, tab => visitedTabs.add(tab), { immediate: true });

const favoritesPage = ref(1);
const favoritesFilters = computed(() => ({ page: favoritesPage.value, favorites: true, valid: visitedTabs.has('favorites') }));
const {
    posts: favorites, total: favoritesTotal, loading: favoritesLoading, failed: favoritesFailed, retry: retryFavorites
} = useHomeLogic(favoritesFilters);

const followDialogOpen = ref(false);
const activeFollowList = ref('following');

function openFollowList(list) {
    activeFollowList.value = list;
    followDialogOpen.value = true;
}

onMounted(loadProfile);
</script>
