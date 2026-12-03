<template>
    <div class="article-browser">
        <div class="workspace-page">
            <section class="browse-main" aria-labelledby="browse-title">
                <h1 id="browse-title" :class="isFavorites ? 'activity-title' : 'browse-title'">{{ title }}</h1>

                <template v-if="filters.valid && !isFavorites">
                    <div class="browse-search-area">
                        <ArticleSearchBar v-model="searchInput" class="browse-search"
                            :placeholder="board ? '搜索此分类' : '搜索文章'" @search="submitSearch" />
                    </div>

                    <div class="browse-controls" role="group" aria-label="文章筛选">
                        <div v-if="canShowHot" class="sort-control" aria-label="文章排序">
                            <button type="button" :aria-pressed="filters.sort === 'latest'" @click="changeSort('latest')">最新</button>
                            <button type="button" :aria-pressed="filters.sort === 'hot'" @click="changeSort('hot')">热门</button>
                        </div>
                        <button v-if="keyword" class="filter-chip" type="button" @click="clearSearch"
                            :aria-label="'清除搜索词 ' + keyword">{{ keyword }} <span aria-hidden="true">×</span></button>
                        <ArticleTagFilter :model-value="tag" @update:model-value="changeTag" />
                    </div>
                </template>

                <div class="result-surface" :aria-busy="loading">
                    <div v-if="loading" class="activity-state" role="status">{{ isFavorites ? '正在加载收藏…' : '正在加载文章…' }}</div>
                    <div v-else-if="failed" class="activity-state" role="alert">
                        <p>{{ isFavorites ? '收藏加载失败' : '文章加载失败' }}</p>
                        <button class="activity-action" type="button" @click="retry">重试</button>
                    </div>
                    <div v-else-if="!filters.valid" class="activity-state">
                        <p>没有找到这个分类</p>
                        <RouterLink class="activity-action" :to="{ name: 'Home' }">查看全部文章</RouterLink>
                    </div>
                    <div v-else-if="!posts.length" class="activity-state" role="status">
                        {{ emptyMessage }}
                    </div>
                    <ul v-else class="article-list" aria-label="文章列表">
                        <li v-for="{ post, postBoard, cover, defaultCover } in articleRows" :key="post.id" class="article-row">
                            <div class="article-summary">
                                <h2 class="row-title">
                                    <RouterLink :to="{ name: 'Article', params: { id: post.id } }">{{ post.title }}</RouterLink>
                                </h2>
                                <div class="row-meta">
                                    <RouterLink v-if="postBoard" class="row-board"
                                        :data-tone="postBoard.tone" :to="boardLocation(postBoard)">
                                        {{ postBoard.title }}
                                    </RouterLink>
                                    <span v-if="post.userName" class="row-author">{{ post.userName }}</span>
                                    <time v-if="post.createTime" :datetime="dateLabel(post.createTime)">{{ dateLabel(post.createTime) }}</time>
                                </div>
                            </div>
                            <div v-if="post.viewCount != null || post.commentCount != null" class="row-stats">
                                <span v-if="post.viewCount != null" :aria-label="post.viewCount + ' 次阅读'">
                                    <UiIcon><View /></UiIcon>{{ post.viewCount }}
                                </span>
                                <span v-if="post.commentCount != null" :aria-label="post.commentCount + ' 条评论'">
                                    <UiIcon><ChatDotRound /></UiIcon>{{ post.commentCount }}
                                </span>
                            </div>
                            <img v-if="cover" :key="cover" class="row-cover row-cover-image" :src="cover" alt=""
                                width="120" height="75" loading="lazy" decoding="async"
                                @error="$event.currentTarget.hidden = true" />
                            <span class="row-cover row-cover--default" :data-cover="defaultCover" aria-hidden="true"></span>
                        </li>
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
import { UiIcon } from '@/components/ui/primitives.js';
import { computed, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { MessageCircleMore as ChatDotRound, Eye as View } from '@/components/ui/icons.js';
import { CATEGORY_ENUM, CATEGORY_NAMES, CONTENT_TYPE_ENUM } from '@/constants';
import { articleBoards, boardForCategory, boardLocation } from '@/views/article/_domain/boards.js';
import ArticleSearchBar from './components/ArticleSearchBar.vue';
import ArticleTagFilter from './components/ArticleTagFilter.vue';
import { articlePageSize, useHomeLogic } from './_hooks/useHomeLogic.js';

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

const isBoardRoute = computed(() => route.name === 'CategoryArticles');
const isFavorites = computed(() => route.name === 'Favorites');
const board = computed(() => articleBoards.find((item) => item.slug === route.params.slug));
const tag = computed(() => typeof route.query.tag === 'string' ? route.query.tag : '');
const keyword = computed(() => typeof route.query.q === 'string' ? route.query.q.trim().slice(0, 100) : '');
const canShowHot = computed(() => route.name === 'Home' && !tag.value && !keyword.value);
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

    return {
        page: page.value,
        sort: canShowHot.value && route.query.sort === 'hot' ? 'hot' : 'latest',
        favorites: isFavorites.value,
        criteria,
        valid: !isBoardRoute.value || Boolean(board.value)
    };
});

const { posts, total, loading, failed, retry } = useHomeLogic(filters);
const defaultCovers = ['software', 'everyday', 'thinking', 'other'];
const articleRows = computed(() => posts.value.map((post) => {
    const postBoard = boardForCategory(post.category);
    const boardCover = postBoard?.slug;
    return {
        post,
        postBoard,
        cover: typeof post.cover === 'string' ? post.cover.trim() : '',
        defaultCover: boardCover && boardCover !== 'other'
            ? boardCover
            : defaultCovers[Number(post.id) % defaultCovers.length] ?? 'other'
    };
}));
const pageCount = computed(() => Math.ceil(total.value / articlePageSize));

watch(() => [route.path, keyword.value], () => { searchInput.value = keyword.value; }, { immediate: true });

const currentLocation = (query) => ({ name: route.name, params: route.params, query });
const pageLocation = (number) => currentLocation({ ...route.query, page: number > 1 ? number : undefined });
function changeTag(value) {
    router.push(currentLocation({ ...route.query, tag: value || undefined, sort: undefined, page: undefined }));
}

function changeSort(sort) {
    router.push(currentLocation({ ...route.query, sort: sort === 'hot' ? 'hot' : undefined, page: undefined }));
}

function submitSearch() {
    router.push(currentLocation({ ...route.query, q: searchInput.value.trim() || undefined, sort: undefined, page: undefined }));
}

function clearSearch() {
    searchInput.value = '';
    submitSearch();
}

const dateLabel = (value) => value.slice(0, 10);
</script>

<style scoped>
.article-browser {
    --browse-surface: var(--bg-color-white);
    --browse-hover: color-mix(in srgb, var(--color-primary) 4%, var(--browse-surface));
    --browse-inset: color-mix(in srgb, var(--text-color-primary) 6%, var(--workspace-content-surface));
    --browse-active: color-mix(in srgb, var(--color-primary) 10%, var(--browse-surface));
    color: var(--text-color-primary);
    font-family: "Inter", "PingFang SC", "Microsoft YaHei", system-ui, sans-serif;
}

.article-list {
    display: grid;
    gap: 16px;
    list-style: none;
    padding: 0;
    margin: 0;
}

[data-tone='blue'] { --board-color: #4f68ab; --board-ink: #354e8c; }
[data-tone='green'] { --board-color: #54806a; --board-ink: #385d4b; }
[data-tone='purple'] { --board-color: #8664a4; --board-ink: #694786; }
[data-tone='neutral'] { --board-color: #77808d; --board-ink: var(--text-color-regular); }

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

.article-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
    padding: 16px 18px;
    border-radius: 12px;
    background: var(--browse-surface);
}

.article-row:hover, .article-row:focus-within { background: var(--browse-hover); }
.article-summary { min-width: 0; margin-inline-end: auto; }
.row-title { margin: 0 0 6px; font-size: 16px; line-height: 1.5; font-weight: 650; overflow-wrap: anywhere; }
.row-title a { color: inherit; text-decoration: none; }
.row-title a:hover { color: var(--color-primary-hover, var(--color-primary)); }

.row-meta, .row-stats, .row-stats span {
    display: flex;
    align-items: center;
    gap: 8px;
    color: var(--text-color-secondary);
    font-size: 12px;
}

.row-meta { flex-wrap: wrap; }
.row-board {
    padding: 2px 7px;
    border-radius: 5px;
    background: color-mix(in srgb, var(--board-color) 12%, var(--browse-surface));
    color: var(--board-ink);
    font-weight: 600;
}
.row-board { text-decoration: none; overflow-wrap: anywhere; }
.row-board:hover { text-decoration: underline; }
.row-author { overflow-wrap: anywhere; }
.row-stats { flex-shrink: 0; gap: 14px; font-variant-numeric: tabular-nums; }
.row-stats span { gap: 5px; }
.row-stats .ui-icon { font-size: 14px; }
.row-cover {
    display: block;
    flex: none;
    width: 120px;
    height: auto;
    aspect-ratio: 8 / 5;
    border-radius: 8px;
    background: var(--browse-inset);
    object-fit: cover;
}
.row-cover--default {
    background-image: url('@/assets/home/article-cover-atlas.jpg');
    background-repeat: no-repeat;
    /* Center-crop the 2:1 illustrations into the 8:5 thumbnail. */
    background-size: 250% 200%;
    background-position: 8.333% 0;
}
.row-cover--default[data-cover='everyday'] { background-position: 91.667% 0; }
.row-cover--default[data-cover='thinking'] { background-position: 8.333% 100%; }
.row-cover--default[data-cover='other'] { background-position: 91.667% 100%; }
.row-cover-image[hidden],
.row-cover-image:not([hidden]) + .row-cover--default { display: none; }

.quiet-button { display: inline-block; }
.pagination { display: flex; align-items: center; justify-content: center; gap: 12px; margin-top: 18px; }

.article-browser :is(a, button, input, select):focus-visible {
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
    .article-list { gap: 12px; }
    .article-row { gap: 12px; padding: 12px 11px; }
    .row-stats { display: none; }
    .row-cover { width: clamp(70px, 20vw, 88px); border-radius: 6px; }
}
</style>
