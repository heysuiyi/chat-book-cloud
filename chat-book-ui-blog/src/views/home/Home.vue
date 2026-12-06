<template>
    <div class="article-browser">
        <div class="workspace-page">
            <section class="browse-main" aria-labelledby="browse-title">
                <h1 id="browse-title" :class="isFavorites ? 'activity-title' : 'browse-title'">{{ title }}</h1>

                <template v-if="filters.valid && !isFavorites">
                    <div class="browse-search-area">
                        <ArticleSearchForm v-model="searchInput" class="browse-search"
                            :label="board ? '搜索此分类' : '搜索文章'"
                            :placeholder="board ? '搜索此分类' : '搜索文章'" @search="submitSearch" />
                    </div>

                    <div class="browse-controls" role="group" aria-label="文章筛选">
                        <div v-if="canChangeSort" class="sort-control" aria-label="文章排序">
                            <button v-for="option in sortOptions" :key="option.value" type="button"
                                :aria-pressed="filters.sort === option.value" @click="changeSort(option.value)">
                                {{ option.label }}
                            </button>
                        </div>
                        <button v-if="keyword" class="filter-chip" type="button" @click="clearSearch"
                            :aria-label="'清除搜索词 ' + keyword">{{ keyword }} <span aria-hidden="true">×</span></button>
                        <ArticleTagFilter :model-value="tag" @update:model-value="changeTag" />
                    </div>
                </template>

                <div class="result-surface">
                    <p v-if="feedbackError" class="recommendation-feedback-error" role="alert">{{ feedbackError }}</p>
                    <UiRequestState v-if="loading" state="loading" :message="isFavorites ? '正在加载收藏…' : '正在加载文章…'" />
                    <UiRequestState v-else-if="failed" state="error" :message="isFavorites ? '收藏加载失败' : '文章加载失败'"
                        @retry="retry" />
                    <UiRequestState v-else-if="!filters.valid" message="没有找到这个分类">
                        <template #actions>
                            <RouterLink class="activity-action" :to="{ name: 'Home' }">查看全部文章</RouterLink>
                        </template>
                    </UiRequestState>
                    <UiRequestState v-else-if="!posts.length" :message="emptyMessage" />
                    <ul v-else ref="articleList" class="activity-list" aria-label="文章列表">
                        <template v-for="post in posts" :key="post.id">
                            <li v-if="dismissedArticles.has(post.id)" class="dismissed-recommendation">
                                <span role="status">已从推荐中隐藏</span>
                                <UiButton :id="`undo-recommendation-${post.id}`" size="small" text
                                    :aria-label="`撤销「${post.title || '无标题'}」的不感兴趣`"
                                    :loading="pendingFeedback.has(post.id)" @click="saveFeedback(post.id, false)">
                                    撤销
                                </UiButton>
                            </li>
                            <ArticleListCard v-else :post="post"
                                :recommendation-id="recommendationId"
                                :recommendation-reason="followReasonLabel(followReasons[post.id], followedTopics[post.id])"
                                :data-recommended-article-id="recommendationId ? post.id : null"
                                @open-article="recordRecommendationClick(post.id)">
                                <template v-if="canGiveFeedback" #actions>
                                    <UiButton class="recommendation-feedback-button" size="small" text title="不感兴趣"
                                        :loading="pendingFeedback.has(post.id)"
                                        :aria-label="`对「${post.title || '无标题'}」不感兴趣`"
                                        @click="saveFeedback(post.id, true)">
                                        <EyeOff v-if="!pendingFeedback.has(post.id)" :size="18" aria-hidden="true" />
                                    </UiButton>
                                </template>
                            </ArticleListCard>
                        </template>
                    </ul>
                </div>

                <nav v-if="filters.valid && !loading && !failed && (page > 1 || pageCount > 1)"
                    class="pagination" aria-label="文章分页">
                    <RouterLink v-if="page > 1" class="quiet-button" :to="pageLocation(page - 1)">上一页</RouterLink>
                    <span>第 {{ page }} 页</span>
                    <RouterLink v-if="page < pageCount" class="quiet-button" :to="pageLocation(page + 1)">下一页</RouterLink>
                </nav>
            </section>
        </div>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import UiButton from '@/components/ui/UiButton.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { EyeOff } from '@/components/ui/icons.js';
import { CATEGORY_ENUM, CATEGORY_NAMES, CONTENT_TYPE_ENUM } from '@/constants';
import { articleBoards } from '@/views/article/_domain/boards.js';
import { setArticleNotInterested } from '@/views/article/_domain/article.js';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import ArticleSearchForm from '@/components/common/ArticleSearchForm.vue';
import ArticleTagFilter from './components/ArticleTagFilter.vue';
import { articlePageSize, useHomeLogic } from './_hooks/useHomeLogic.js';
import { useRecommendationTracking } from '@/views/article/_hooks/useRecommendationTracking.js';
import { getAccessToken } from '@/utils/token.js';
import { loginLocation } from '@/router/login-return.js';

const route = useRoute();
const router = useRouter();
const searchInput = ref('');

const legacyCategories = {
    Backend: CATEGORY_ENUM.BACKEND,
    Frontend: CATEGORY_ENUM.FRONTEND,
    Mysql: CATEGORY_ENUM.MYSQL,
    Algorithm: CATEGORY_ENUM.ALGORITHM
};
const legacyTypes = { Learn: CONTENT_TYPE_ENUM.LEARN, Practice: CONTENT_TYPE_ENUM.PRACTICE };
const defaultHomeSort = 'recommend';
const sortOptions = [
    { value: 'recommend', label: '推荐' },
    { value: 'latest', label: '最新' },
    { value: 'hot', label: '热门' }
];

const isBoardRoute = computed(() => route.name === 'CategoryArticles');
const isFavorites = computed(() => route.name === 'Favorites');
const board = computed(() => articleBoards.find((item) => item.slug === route.params.slug));
const tag = computed(() => typeof route.query.tag === 'string' ? route.query.tag : '');
const keyword = computed(() => typeof route.query.q === 'string' ? route.query.q.trim().slice(0, 100) : '');
const canChangeSort = computed(() => route.name === 'Home' && !tag.value && !keyword.value);
const page = computed(() => {
    const number = Number(route.query.page);
    return Number.isSafeInteger(number) && number > 0 && number <= 100000 ? number : 1;
});
const title = computed(() => {
    if (isFavorites.value) return '我的收藏';
    if (board.value) return board.value.title;
    if (isBoardRoute.value) return '文章分类';
    if (legacyCategories[route.name] != null) return CATEGORY_NAMES[legacyCategories[route.name]];
    if (route.name === 'Learn') return '学习';
    if (route.name === 'Practice') return '实战';
    return '全部文章';
});
const emptyMessage = computed(() => {
    if (isFavorites.value) return '还没有收藏文章';
    return tag.value || keyword.value ? '没有找到匹配的文章' : '这里还没有文章';
});

const filters = computed(() => {
    const criteria = {};
    if (board.value) criteria.categories = board.value.categories;
    if (legacyCategories[route.name] != null) criteria.category = legacyCategories[route.name];
    if (legacyTypes[route.name] != null) criteria.contentType = legacyTypes[route.name];
    if (tag.value) criteria.authorTagName = tag.value;
    if (keyword.value) criteria.keyword = keyword.value;
    const sort = canChangeSort.value
        ? sortOptions.find(option => option.value === route.query.sort)?.value ?? defaultHomeSort
        : 'latest';

    return {
        page: page.value,
        sort,
        favorites: isFavorites.value,
        criteria,
        valid: !isBoardRoute.value || Boolean(board.value)
    };
});

const { posts, total, loading, failed, recommendationId, followReasons, followedTopics, retry } = useHomeLogic(filters);
const articleList = ref(null);
const { recordRecommendationClick } = useRecommendationTracking(articleList, recommendationId);
const pageCount = computed(() => Math.ceil(total.value / articlePageSize));
const signedIn = ref(Boolean(getAccessToken()));
const canGiveFeedback = computed(() => signedIn.value && canChangeSort.value && filters.value.sort === 'recommend');
const dismissedArticles = reactive(new Set());
const pendingFeedback = reactive(new Set());
const feedbackError = ref('');
let feedbackRevision = 0;

function resetFeedback() {
    feedbackRevision++;
    dismissedArticles.clear();
    pendingFeedback.clear();
    feedbackError.value = '';
}

async function saveFeedback(articleId, notInterested) {
    if (pendingFeedback.has(articleId)) return;
    if (!getAccessToken()) {
        await router.push(loginLocation(route));
        return;
    }
    const revision = feedbackRevision;
    pendingFeedback.add(articleId);
    feedbackError.value = '';
    try {
        await setArticleNotInterested(articleId, notInterested);
        if (revision !== feedbackRevision) return;
        if (notInterested) {
            dismissedArticles.add(articleId);
        } else {
            dismissedArticles.delete(articleId);
            retry();
        }
    } catch {
        if (revision === feedbackRevision) {
            feedbackError.value = notInterested ? '保存失败，请重试' : '撤销失败，请重试';
        }
    } finally {
        if (revision === feedbackRevision) pendingFeedback.delete(articleId);
    }
    if (notInterested && revision === feedbackRevision && dismissedArticles.has(articleId)) {
        await nextTick();
        if (revision === feedbackRevision) {
            document.getElementById(`undo-recommendation-${articleId}`)?.focus({ preventScroll: true });
        }
    }
}

function handleTokenStorage(event) {
    if (event.key !== 'token' && event.key !== null) return;
    signedIn.value = Boolean(getAccessToken());
    resetFeedback();
    if (canChangeSort.value && filters.value.sort === 'recommend') retry();
}

watch(filters, resetFeedback, { flush: 'sync' });
onMounted(() => window.addEventListener('storage', handleTokenStorage));
onBeforeUnmount(() => {
    window.removeEventListener('storage', handleTokenStorage);
    resetFeedback();
});

function followReasonLabel(source, matchedTopics) {
    switch (source) {
        case 'FOLLOWED_AUTHOR': return '来自你关注的作者';
        case 'FOLLOWED_TOPIC': {
            const names = Array.isArray(matchedTopics)
                ? matchedTopics.map(topic => typeof topic?.name === 'string' ? topic.name.trim() : '')
                    .filter(Boolean).slice(0, 2)
                : [];
            return names.length ? `来自你关注的主题 · ${names.join('、')}` : '来自你关注的主题';
        }
        default: return undefined;
    }
}

watch(() => [route.path, keyword.value], () => { searchInput.value = keyword.value; }, { immediate: true });

const currentLocation = (query) => ({ name: route.name, params: route.params, query });
const pageLocation = (number) => currentLocation({ ...route.query, page: number > 1 ? number : undefined });
function changeTag(value) {
    router.push(currentLocation({ ...route.query, tag: value || undefined, sort: undefined, page: undefined }));
}

function changeSort(sort) {
    router.push(currentLocation({ ...route.query, sort: sort === defaultHomeSort ? undefined : sort, page: undefined }));
}

function submitSearch(value) {
    router.push(currentLocation({ ...route.query, q: value || undefined, sort: undefined, page: undefined }));
}

function clearSearch() {
    searchInput.value = '';
    submitSearch('');
}
</script>

<style scoped>
.article-browser {
    --browse-surface: var(--bg-color-white);
    --browse-inset: color-mix(in srgb, var(--text-color-primary) 6%, var(--workspace-content-surface));
    --browse-active: color-mix(in srgb, var(--color-primary) 10%, var(--browse-surface));
    color: var(--text-color-primary);
    font-family: "Inter", "PingFang SC", "Microsoft YaHei", system-ui, sans-serif;
}

.recommendation-feedback-button {
    width: 36px;
    min-height: 36px;
    padding: 0;
}

.dismissed-recommendation {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    min-height: 54px;
    padding: 8px 16px;
    color: var(--text-color-secondary);
    font-size: 13px;
}

.recommendation-feedback-error {
    color: var(--color-danger);
    font-size: 13px;
}

.browse-title {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);
    white-space: nowrap;
}

.browse-search-area {
    --search-decoration: color-mix(in srgb, var(--color-primary) 17%, transparent);
    --search-wash: color-mix(in srgb, var(--color-primary) 7%, var(--workspace-content-surface));
    position: relative;
    isolation: isolate;
    display: grid;
    align-content: center;
    min-height: 112px;
    margin-bottom: 16px;
    padding: 22px clamp(16px, 4%, 48px);
    overflow: clip;
    border-radius: 16px;
    background:
        radial-gradient(ellipse at 5% 90%, var(--search-wash), transparent 57%),
        radial-gradient(ellipse at 96% 10%, var(--search-wash), transparent 58%),
        color-mix(in srgb, var(--bg-color-white) 42%, var(--workspace-content-surface));
}

.browse-search-area::before,
.browse-search-area::after {
    content: '';
    position: absolute;
    z-index: -1;
    pointer-events: none;
}

.browse-search-area::before {
    inset: auto auto -105px -42px;
    width: 290px;
    height: 220px;
    background: repeating-radial-gradient(ellipse, transparent 0 11px, var(--search-decoration) 12px 13px, transparent 14px 20px);
    mask-image: radial-gradient(ellipse, #000 18%, transparent 71%);
}

.browse-search-area::after {
    inset: -14px clamp(22px, 5%, 72px) auto auto;
    width: 104px;
    height: 122px;
    border-radius: 13px;
    background:
        radial-gradient(circle, var(--search-decoration) 1px, transparent 1.6px) 5px 4px / 9px 9px,
        color-mix(in srgb, var(--bg-color-white) 56%, var(--search-wash));
    box-shadow: 10px 9px 0 color-mix(in srgb, var(--color-primary) 7%, transparent);
    transform: rotate(17deg);
}

.browse-search-area .browse-search {
    --search-shell-bg: color-mix(in srgb, var(--bg-color-white) 90%, var(--workspace-content-surface));
}

.browse-controls {
    position: sticky;
    top: 0;
    z-index: 2;
    display: flex;
    align-items: center;
    gap: 12px;
    padding-block: 8px 12px;
    background: var(--workspace-content-surface);
}

.sort-control {
    display: flex;
    align-items: center;
    background: var(--browse-inset);
    border-radius: 9px;
    padding: 3px;
}

.sort-control button, .filter-chip, .quiet-button {
    border: 0;
    border-radius: 7px;
    padding: 7px 12px;
    color: var(--text-color-regular);
    background: transparent;
    font: inherit;
    font-size: 13px;
    text-decoration: none;
    cursor: pointer;
}

.sort-control button[aria-pressed='true'] {
    color: var(--text-color-primary);
    background: var(--browse-surface);
    font-weight: 650;
}

.pagination { font-size: 13px; color: var(--text-color-secondary); }
.filter-chip, .quiet-button { background: var(--browse-inset); overflow-wrap: anywhere; }
.filter-chip { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.filter-chip:hover, .quiet-button:hover { background: var(--browse-active); }

.quiet-button { display: inline-block; }
.pagination { display: flex; align-items: center; justify-content: center; gap: 12px; margin-top: 18px; }

.article-browser :is(a, button, select):focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: 2px;
}

@media (max-width: 1100px) {
    .browse-search-area::before,
    .browse-search-area::after { opacity: 0.55; }
}

@media (max-width: 820px) {
    .browse-search-area { min-height: 78px; margin-bottom: 12px; padding: 12px; }
    .browse-search-area::before,
    .browse-search-area::after { display: none; }
}
</style>
