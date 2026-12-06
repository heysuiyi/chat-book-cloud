<template>
    <section class="workspace-page creator-statistics-page" aria-label="数据统计">
        <div class="creator-statistics">
            <UiRequestState v-if="dashboardLoading" state="loading" message="正在加载数据统计…" />
            <UiRequestState v-else-if="dashboardFailed" state="error" message="数据统计暂不可用" @retry="fetchDashboard" />
            <CreatorDashboard v-else-if="dashboard" :dashboard="dashboard" />
        </div>

        <section class="recent-articles" aria-labelledby="recent-articles-title">
            <h2 id="recent-articles-title" class="recent-articles-title">近期文章</h2>

            <UiRequestState v-if="loading" state="loading" message="正在加载文章…" />
            <UiRequestState v-else-if="failed" state="error" message="文章加载失败" @retry="fetchArticles" />
            <ul v-else-if="articles.length" class="activity-list" aria-labelledby="recent-articles-title">
                <ArticleListCard v-for="article in articles" :key="article.id" :post="article" heading="h3" detailed>
                    <template #actions>
                        <UiButton link type="primary" @click="handleEdit(article)">编辑</UiButton>
                        <UiButton v-if="article.status === 2" link @click="handleUnpublish(article)">下架</UiButton>
                        <UiButton v-if="article.status === 3" link @click="handleRepublish(article)">重新发布</UiButton>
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
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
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
