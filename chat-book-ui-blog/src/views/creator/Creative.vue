<template>
    <section class="workspace-page creator-statistics-page" aria-label="数据统计">
        <div class="creator-statistics">
            <header class="creator-overview" aria-label="数据概览">
                <dl class="creator-overview__published">
                    <dt>已发布文章</dt>
                    <dd>{{ formatTotal('articleCount') }}</dd>
                </dl>
                <dl class="creator-overview__metrics" aria-label="累计互动">
                    <div v-for="metric in metrics" :key="metric.key">
                        <dt>{{ metric.label }}</dt>
                        <dd>{{ formatTotal(metric.key) }}</dd>
                    </div>
                </dl>
                <RouterLink class="creator-overview__write" :to="{ name: 'Write' }">
                    写文章 <ArrowUpRight aria-hidden="true" />
                </RouterLink>
            </header>
            <UiRequestState v-if="dashboardLoading" state="loading" message="正在加载数据统计…" />
            <UiRequestState v-else-if="dashboardFailed" state="error" message="数据统计暂不可用" @retry="fetchDashboard" />
            <CreatorDashboard v-else-if="dashboard" :dashboard="dashboard" />
        </div>

        <section class="recent-articles" aria-labelledby="recent-articles-title">
            <h2 id="recent-articles-title" class="recent-articles-title">近期文章</h2>

            <UiRequestState v-if="loading" state="loading" message="正在加载文章…" />
            <UiRequestState v-else-if="failed" state="error" message="文章加载失败" @retry="fetchArticles" />
            <ul v-else-if="articles.length" class="activity-list" aria-labelledby="recent-articles-title">
                <ArticleListCard v-for="article in articles" :key="article.id" :post="article" heading="h3" detailed title-link-only>
                    <template #meta><ArticleManagementStatus :key="article.moderationId" :article="article" @review-requested="fetchArticles" /></template>
                    <template #actions>
                        <UiButton v-if="!article.moderationId && article.status !== 1" link type="primary" @click="handleEdit(article)">编辑</UiButton>
                        <UiButton v-if="article.status === 2" link @click="handleUnpublish(article)">撤回</UiButton>
                        <UiButton v-if="article.status === 3 && !article.moderationId" link @click="handleRepublish(article)">重新发布</UiButton>
                        <UiButton link type="danger" @click="handleDelete(article)">删除</UiButton>
                    </template>
                </ArticleListCard>
            </ul>
            <UiRequestState v-else message="暂无文章" />

            <div class="activity-page-control" v-if="totalArticles > pageSize">
                <UiPagination label="我的文章分页" :total="totalArticles" :page-size="pageSize"
                    :current-page="currentPage" :disabled="loading" @update:current-page="handlePageChange" />
            </div>
        </section>
    </section>
</template>

<script setup>
import { ArrowUpRight } from '@/components/ui/icons.js';
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import ArticleManagementStatus from '@/views/article/components/ArticleManagementStatus.vue';
import CreatorDashboard from './components/CreatorDashboard.vue';
import { useCreativeLogic } from './_hooks/useCreativeLogic.js';

const {
    articles,
    totalArticles,
    pageSize,
    currentPage,
    loading,
    failed,
    fetchArticles,
    handlePageChange,
    dashboard,
    dashboardLoading,
    dashboardFailed,
    fetchDashboard,
    handleEdit,
    handleDelete, handleUnpublish, handleRepublish
} = useCreativeLogic();

const metrics = [
    { key: 'viewCount', label: '阅读' },
    { key: 'commentCount', label: '评论' },
    { key: 'praiseCount', label: '点赞' },
    { key: 'collectCount', label: '收藏' }
];
const formatter = new Intl.NumberFormat('zh-CN');

function formatTotal(key) {
    const total = dashboard.value?.totals[key];
    return total == null ? '—' : formatter.format(total);
}
</script>

<style scoped>
.creator-statistics-page {
    --creator-gap: 12px;
    --creator-panel-radius: 8px;
    --creator-row-surface: color-mix(in srgb, var(--text-color-primary) 5%, var(--activity-card));
    width: 100%;
    gap: var(--creator-gap);
    padding: clamp(12px, 1.3vw, 20px);
}

.creator-statistics {
    container-type: inline-size;
    display: grid;
    gap: var(--creator-gap);
}

.creator-overview {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    align-items: center;
    gap: 8px 16px;
    padding: 8px 14px;
    border-radius: var(--creator-panel-radius);
    background: var(--activity-card);
    font-variant-numeric: tabular-nums;
}

.creator-overview dl, .creator-overview dd { margin: 0; }

.creator-overview__published {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    align-content: center;
    gap: 4px 8px;
    min-height: 46px;
    padding: 6px 12px;
    border-radius: 6px;
    background: var(--activity-tint);
    color: var(--color-primary-active);
}

.creator-overview__published dt { font-size: 13px; font-weight: 600; }
.creator-overview__published dd { font-size: 23px; font-weight: 700; line-height: 1.2; }

.creator-overview__metrics {
    display: flex;
    flex-wrap: wrap;
    gap: 6px 12px;
}

.creator-overview__metrics > div {
    display: flex;
    align-items: baseline;
    gap: 5px;
    font-size: 13px;
}

.creator-overview__metrics > div + div {
    padding-inline-start: 12px;
    border-inline-start: 1px solid color-mix(in srgb, var(--text-color-primary) 14%, transparent);
}

.creator-overview__metrics dt { color: var(--text-color-secondary); }
.creator-overview__metrics dd { font-weight: 650; }

.creator-overview__write {
    display: inline-flex;
    align-items: center;
    justify-self: end;
    gap: 4px;
    padding-block: 6px;
    color: var(--color-primary-active);
    font-size: 13px;
    text-decoration: none;
    white-space: nowrap;
}

.creator-overview__write svg { width: 14px; height: 14px; }
.creator-overview__write:hover { text-decoration: underline; }
.creator-overview__write:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }

@container (max-width: 620px) {
    .creator-overview { grid-template-columns: minmax(0, 1fr) auto; }
    .creator-overview__published { justify-self: start; }
    .creator-overview__metrics { grid-area: 2 / 1 / auto / -1; }
    .creator-overview__metrics > div + div { padding-inline-start: 0; border: 0; }
}

.recent-articles {
    padding: 12px 14px;
    border-radius: var(--creator-panel-radius);
    background: var(--activity-card);
}

.recent-articles-title {
    margin: 0 0 8px;
    font-size: 16px;
    font-weight: 650;
}

.recent-articles .activity-list { gap: 4px; }

.recent-articles .article-row {
    padding: 10px 12px;
    border-radius: 6px;
    background: var(--creator-row-surface);
}

.recent-articles .article-row:is(:hover, :focus-within) { background: var(--activity-tint); }
.recent-articles :deep(.row-cover) { width: clamp(56px, 16cqi, 88px); }
.recent-articles .activity-page-control { margin-top: 10px; }
</style>
