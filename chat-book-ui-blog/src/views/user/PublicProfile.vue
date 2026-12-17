<template>
    <div :class="{ 'public-page c-user-profile': !inChat }">
        <RouterLink v-if="!inChat" class="public-page__brand" :to="{ name: 'Home' }" aria-label="平安喜乐首页">
            <img :src="logoUrl" alt="" width="24" height="24" />平安喜乐
        </RouterLink>
        <component :is="inChat ? 'div' : 'main'"
            :class="inChat ? 'workspace-page' : 'c-user-page__container c-user-profile__container'">
            <RouterLink v-if="inChat" class="activity-action public-profile__back"
                :to="{ name: 'UserSearch', query: route.query }">返回查找</RouterLink>
            <UiRequestState v-if="profileLoading" state="loading" message="正在加载用户主页…" />
            <UiRequestState v-else-if="!profile" state="error" message="用户主页不可用" @retry="loadProfile" />
            <template v-else>
                <header class="public-profile" :class="inChat ? 'c-glass-panel' : 'profile-identity'">
                    <UiAvatar :size="inChat ? 72 : 104" :src="profile.photo" aria-hidden="true">
                        {{ profile.username?.slice(0, 1) }}
                    </UiAvatar>
                    <div class="public-profile__identity">
                        <h1 :class="{ 'activity-title': inChat }">{{ profile.username }}</h1>
                        <span class="profile-identity__id">ID {{ profile.userId }}</span>
                        <p v-if="profile.profile?.trim()" class="profile-identity__bio">{{ profile.profile }}</p>
                    </div>
                    <UiButton v-if="relation !== null" class="public-profile__follow" round
                        :type="relation < 0 ? 'primary' : undefined" :loading="followLoading"
                        @click="toggleFollow">{{ followLabel }}</UiButton>
                    <button v-else-if="relationFailed" class="activity-action" type="button" @click="loadProfile">
                        重试加载关注状态
                    </button>
                </header>

                <template v-if="!inChat">
                    <template v-if="activity">
                        <ProfileMetrics :statistics="statistics" />
                        <ProfileActivity :days="activity.dailyArticles" />
                    </template>
                    <UiRequestState v-else-if="activityFailed" state="error" message="创作数据暂不可用" @retry="loadActivity" />
                    <UiRequestState v-else state="loading" message="正在加载创作数据…" />
                </template>
                <h2 class="public-profile__section-title">已发布的文章</h2>
                <ul v-if="articles.length" class="activity-list" aria-label="已发布的文章">
                    <ArticleListCard v-for="article in articles" :key="article.id" :post="article" heading="h3" />
                </ul>
                <UiRequestState v-if="articlesLoading" state="loading" message="正在加载文章…" />
                <UiRequestState v-else-if="articlesFailed" state="error" message="文章加载失败" @retry="loadArticles" />
                <UiRequestState v-else-if="!articles.length" message="暂无公开文章" />
                <UiButton v-else-if="articles.length < articleTotal" class="public-profile__more" @click="loadArticles">
                    加载更多文章
                </UiButton>
            </template>
        </component>
        <SiteFooter v-if="!inChat" />
    </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import SiteFooter from '@/components/common/SiteFooter.vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { checkLogin } from '@/utils/http.js';
import { getAccessToken } from '@/utils/token.js';
import { notify } from '@/utils/feedback.js';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { getAuthorActivity, getAuthorArticlePage } from '@/views/article/_domain/article.js';
import { followUser, unfollowUser, getPublicProfile, getUserBySelf, getFriendRelation } from './_domain/user.js';
import ProfileActivity from './components/ProfileActivity.vue';
import ProfileMetrics from './components/ProfileMetrics.vue';

const emit = defineEmits(['relationship-changed']);
const route = useRoute();
const inChat = computed(() => route.name === 'ChatPublicProfile');
const logoUrl = import.meta.env.BASE_URL + 'favicon.svg';
const profile = ref(null);
const profileLoading = ref(true);
const activity = ref(null);
const activityFailed = ref(false);
const statistics = computed(() => ({
    followCount: profile.value.followCount,
    fansCount: profile.value.fansCount,
    articleCount: activity.value.articleCount,
    praiseCount: activity.value.praiseCount,
    viewCount: activity.value.viewCount
}));
const relation = ref(null);
const relationFailed = ref(false);
const followLoading = ref(false);
const articles = ref([]);
const articleTotal = ref(0);
const articlesLoading = ref(false);
const articlesFailed = ref(false);
const followLabel = computed(() => ({
    '-2': '回关', '-1': '关注作者', 0: '已关注 · 取消关注', 1: '已互关 · 取消关注'
})[relation.value]);
let profileRequest = 0;
let articlePage = 1;

async function loadActivity() {
    const request = profileRequest;
    activityFailed.value = false;
    try {
        const result = await getAuthorActivity(profile.value.userId);
        if (request !== profileRequest) return;
        if (!Array.isArray(result?.dailyArticles) || !result.dailyArticles.length) throw new Error('创作数据为空');
        activity.value = result;
    } catch {
        if (request === profileRequest) activityFailed.value = true;
    }
}

async function loadArticles() {
    if (!profile.value || articlesLoading.value) return;
    const request = profileRequest;
    articlesLoading.value = true;
    articlesFailed.value = false;
    try {
        const result = await getAuthorArticlePage(profile.value.userId, articlePage, 10);
        if (request !== profileRequest) return;
        articles.value = [...articles.value, ...result.list];
        articleTotal.value = result.total;
        articlePage++;
    } catch {
        if (request === profileRequest) articlesFailed.value = true;
    } finally {
        if (request === profileRequest) articlesLoading.value = false;
    }
}

async function loadProfile() {
    const request = ++profileRequest;
    profile.value = null;
    profileLoading.value = true;
    relation.value = null;
    relationFailed.value = false;
    activity.value = null;
    activityFailed.value = false;
    followLoading.value = false;
    articles.value = [];
    articleTotal.value = 0;
    articlesLoading.value = false;
    articlesFailed.value = false;
    articlePage = 1;

    const userId = Number(route.params.userId);
    try {
        if (!/^\d+$/.test(route.params.userId) || userId < 1 || userId > 2147483647) return;
        const result = await getPublicProfile(userId);
        if (request !== profileRequest) return;
        profile.value = result;
        loadArticles();
        if (!inChat.value) loadActivity();
    } catch {
        return;
    } finally {
        if (request === profileRequest) profileLoading.value = false;
    }

    if (!getAccessToken()) {
        relation.value = -1;
        return;
    }
    try {
        const self = await getUserBySelf();
        if (request !== profileRequest) return;
        if (Number(self.userId) === userId) return;
        const result = await getFriendRelation(userId);
        if (request === profileRequest) relation.value = result;
    } catch {
        if (request === profileRequest) relationFailed.value = true;
    }
}

async function toggleFollow() {
    if (followLoading.value || !checkLogin()) return;
    const request = profileRequest;
    const { userId } = profile.value;
    followLoading.value = true;
    try {
        const wasFollowing = relation.value >= 0;
        const message = wasFollowing ? await unfollowUser(userId) : await followUser(userId);
        emit('relationship-changed');
        if (request !== profileRequest) return;
        notify.success(message);
        try {
            const result = await getFriendRelation(userId);
            if (request !== profileRequest) return;
            relation.value = result;
            if (Number.isFinite(profile.value.fansCount)) {
                profile.value.fansCount += Number(result >= 0) - Number(wasFollowing);
            }
        } catch {
            if (request !== profileRequest) return;
            relation.value = null;
            relationFailed.value = true;
        }
    } catch {
        // The request interceptor displays the failure.
    } finally {
        if (request === profileRequest) followLoading.value = false;
    }
}

watch(() => route.params.userId, loadProfile, { immediate: true });
</script>

<style scoped>
.public-profile__back { align-self: flex-start; display: inline-block; margin-bottom: 16px; }
.public-profile.c-glass-panel { display: flex; flex-wrap: wrap; align-items: center; gap: 16px; padding: 20px; }
.public-profile__identity { display: flex; flex-direction: column; min-width: 0; max-width: 100%; overflow-wrap: anywhere; }
.c-glass-panel .public-profile__identity { flex: 1 1 180px; }
.public-profile__identity .activity-title { margin: 0; }
.public-profile__section-title { margin: 24px 0 12px; font-size: 18px; }
.public-profile__more { align-self: flex-start; margin-top: 16px; }
.public-page { display: flex; flex-direction: column; min-height: 100dvh; }
.public-page__brand {
    display: inline-flex;
    align-self: flex-start;
    align-items: center;
    gap: 8px;
    margin: 18px clamp(16px, 2vw, 32px);
    color: inherit;
    text-decoration: none;
    font-weight: 650;
}
.public-page main { flex: 1; }
.public-page .public-profile :is(a, button) { margin-top: 16px; border-radius: 24px; }
.public-page .public-profile__follow { min-height: 36px; padding-inline: 20px; }
.public-page .public-profile + .ui-request-state { margin-top: 30px; }
.public-page .profile-metrics { margin-bottom: 0; }
.public-page .public-profile__section-title {
    margin: 36px 0 0;
    padding-bottom: 12px;
    border-bottom: 1px solid var(--profile-line);
    font-size: 16px;
}
.public-page .public-profile__more { display: flex; margin-inline: auto; }
</style>
