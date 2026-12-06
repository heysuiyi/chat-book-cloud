<template>
    <div class="c-user-page c-user-profile">
        <header class="c-user-profile__hero">
            <div class="c-user-page__container c-user-profile__container c-user-profile__header-layout">
                <UiAvatar :size="96" :src="user.photo" class="c-user-profile__avatar" />
                <div class="c-user-profile__identity">
                    <div class="c-user-profile__name">
                        <h1>{{ user.username || '用户' }}</h1>
                        <RouterLink :to="{ name: 'ProfileEdit' }" class="c-user-profile__edit" aria-label="编辑资料" title="编辑资料">
                            <Pencil aria-hidden="true" />
                        </RouterLink>
                    </div>
                    <dl class="c-user-profile__stats" aria-label="个人数据">
                        <div v-for="metric in metrics" :key="metric.key" class="c-user-profile__stat"
                            :class="{ 'c-user-profile__stat--interactive': metric.list }">
                            <dt>{{ metric.label }}</dt>
                            <dd>
                                <button v-if="metric.list" class="c-user-profile__stat-button" type="button" aria-haspopup="dialog"
                                    :aria-label="`${metric.label} ${statistics[metric.key] ?? '暂无数据'}`"
                                    @click="openFollowList(metric.list)">{{ statistics[metric.key] ?? '—' }}</button>
                                <template v-else>{{ statistics[metric.key] ?? '—' }}</template>
                            </dd>
                        </div>
                    </dl>
                    <p v-if="user.profile?.trim()" class="c-user-profile__bio">{{ user.profile }}</p>
                </div>
                <label class="c-user-profile__theme">
                    <span>主题</span>
                    <select :value="siteTheme" @change="setSiteTheme($event.target.value)">
                        <option v-for="option in themeOptions" :key="option.id" :value="option.id">
                            {{ option.name }}
                        </option>
                    </select>
                </label>
            </div>
        </header>

        <UiTabs v-model="activeTab" :tabs="tabs" class="c-user-page__container c-user-profile__container c-user-profile__articles">
            <template #actions>
                <div class="c-user-profile__actions">
                    <RouterLink :to="{ name: 'ReaderTopics' }" class="c-user-profile__manage">主题关注</RouterLink>
                    <RouterLink :to="{ name: 'ReaderRecommendationFeedback' }" class="c-user-profile__manage">
                        推荐反馈
                    </RouterLink>
                    <RouterLink v-if="activeTab === 'articles'" :to="{ name: 'Content' }" class="c-user-profile__manage">
                        管理文章
                        <ArrowUpRight aria-hidden="true" />
                    </RouterLink>
                </div>
            </template>
            <template #articles>
                <UiRequestState v-if="loading" state="loading" message="正在加载文章…" />
                <ul v-else-if="posts.length" class="activity-list" aria-label="我的文章">
                    <ArticleListCard v-for="post in posts" :key="post.id" :post="post" />
                </ul>
                <div v-else class="c-user-profile__empty">
                    <BookOpen aria-hidden="true" />
                    <p role="status">暂无文章</p>
                    <RouterLink :to="{ name: 'Write' }">写文章</RouterLink>
                </div>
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
        <ProfileFollowDialog v-model="followDialogOpen" v-model:active="activeFollowList"
            :fans-count="statistics.fansCount" :follow-count="statistics.followCount" @changed="fetchFollowCounts" />
    </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import UiTabs from '@/components/ui/UiTabs.vue';
import { ArrowUpRight, BookOpen, Pencil } from '@/components/ui/icons.js';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { useSiteTheme } from '@/composables/useSiteTheme.js';
import { articlePageSize, useHomeLogic } from '@/views/home/_hooks/useHomeLogic.js';
import { useProfileLogic } from './Profile/_hooks/useProfileLogic.js';
import UserHistory from './UserHistory.vue';
import ProfileFollowDialog from './components/ProfileFollowDialog.vue';

const metrics = [
    { key: 'followCount', label: '关注', list: 'following' },
    { key: 'fansCount', label: '粉丝', list: 'fans' },
    { key: 'praiseCount', label: '获赞' },
    { key: 'viewCount', label: '阅读' }
];
const { user, posts, loading, statistics, fetchFollowCounts, loadProfile } = useProfileLogic();
const { siteTheme, themeOptions, setSiteTheme } = useSiteTheme();
const activeTab = ref('articles');
const visitedTabs = reactive(new Set());
const tabs = computed(() => [
    { name: 'articles', label: statistics.value.articleCount == null ? '我的文章' : `我的文章 ${statistics.value.articleCount}` },
    { name: 'favorites', label: '我的收藏' },
    { name: 'history', label: '浏览历史' }
]);
watch(activeTab, tab => visitedTabs.add(tab));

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
