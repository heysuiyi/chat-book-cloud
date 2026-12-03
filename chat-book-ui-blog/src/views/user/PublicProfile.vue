<template>
    <div class="workspace-page">
        <RouterLink v-if="route.name === 'ChatPublicProfile'" class="activity-action public-profile__back"
            :to="{ name: 'UserSearch', query: route.query }">返回查找</RouterLink>
        <p v-if="profileLoading" class="activity-state" role="status">正在加载用户主页…</p>
        <div v-else-if="!profile" class="activity-state" role="alert">
            <span>用户主页不可用</span>
            <button class="activity-action" type="button" @click="loadProfile">重试</button>
        </div>
        <template v-else>
            <header class="public-profile c-glass-panel">
                <UiAvatar :size="72" :src="profile.photo">{{ profile.username?.slice(0, 1) }}</UiAvatar>
                <div class="public-profile__identity">
                    <h1 class="activity-title">{{ profile.username }}</h1>
                    <small>用户 ID {{ profile.userId }}</small>
                    <p v-if="profile.profile">{{ profile.profile }}</p>
                </div>
                <RouterLink v-if="isSelf" class="activity-action" :to="{ name: 'Profile' }">我的主页</RouterLink>
                <UiButton v-else-if="relation !== null" type="primary" :plain="relation >= 0"
                    :loading="followLoading" @click="toggleFollow">{{ followLabel }}</UiButton>
                <button v-else-if="relationFailed" class="activity-action" type="button" @click="loadProfile">
                    重试加载关注状态
                </button>
            </header>

            <h2 class="public-profile__section-title">已发布的文章</h2>
            <ul v-if="articles.length" class="activity-list" aria-label="已发布的文章">
                <ArticleListCard v-for="article in articles" :key="article.id" :post="article" heading="h3" />
            </ul>
            <p v-if="articlesLoading" class="activity-state" role="status">正在加载文章…</p>
            <div v-else-if="articlesFailed" class="activity-state" role="alert">
                <span>文章加载失败</span>
                <button class="activity-action" type="button" @click="loadArticles">重试</button>
            </div>
            <p v-else-if="!articles.length" class="activity-state">暂无公开文章</p>
            <UiButton v-else-if="articles.length < articleTotal" class="public-profile__more" @click="loadArticles">
                加载更多文章
            </UiButton>
        </template>
    </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import { checkLogin } from '@/utils/http.js';
import { getAccessToken } from '@/utils/token.js';
import { notify } from '@/utils/feedback.js';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { getAuthorArticlePage } from '@/views/article/_domain/article.js';
import { followUser, unfollowUser, getPublicProfile, getUserBySelf, getFriendRelation } from './_domain/user.js';

const emit = defineEmits(['relationship-changed']);
const route = useRoute();
const profile = ref(null);
const profileLoading = ref(true);
const isSelf = ref(false);
const relation = ref(null);
const relationFailed = ref(false);
const followLoading = ref(false);
const articles = ref([]);
const articleTotal = ref(0);
const articlesLoading = ref(false);
const articlesFailed = ref(false);
const followLabel = computed(() => ({
    '-2': '回关', '-1': '关注', 0: '已关注 · 取消关注', 1: '已互关 · 取消关注'
})[relation.value]);
let profileRequest = 0;
let articlePage = 1;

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
    isSelf.value = false;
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
        isSelf.value = Number(self?.userId ?? self?.id) === userId;
        if (isSelf.value) return;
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
        const message = relation.value >= 0 ? await unfollowUser(userId) : await followUser(userId);
        emit('relationship-changed');
        if (request !== profileRequest) return;
        notify.success(message);
        try {
            const result = await getFriendRelation(userId);
            if (request === profileRequest) relation.value = result;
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
.public-profile { display: flex; flex-wrap: wrap; align-items: center; gap: 16px; padding: 20px; }
.public-profile__identity { flex: 1 1 180px; min-width: 0; overflow-wrap: anywhere; }
.public-profile__identity h1 { margin: 0; }
.public-profile__identity small { color: var(--text-color-secondary); }
.public-profile__identity p { margin: 8px 0 0; }
.public-profile__section-title { margin: 24px 0 12px; font-size: 18px; }
.public-profile__more { align-self: flex-start; margin-top: 16px; }
</style>
