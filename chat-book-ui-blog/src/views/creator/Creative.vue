<template>
    <div class="workspace-page">
        <h1 class="activity-title">数据统计</h1>
        <div class="creator-statistics">
            <UiRequestState v-if="dashboardLoading" state="loading" message="正在加载数据统计…" />
            <UiRequestState v-else-if="dashboardFailed" state="error" message="数据统计暂不可用" @retry="fetchDashboard" />
            <CreatorDashboard v-else-if="dashboard" :dashboard="dashboard" />
        </div>

        <!-- 文章列表卡片 -->
        <section aria-labelledby="recent-articles-title">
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
    </div>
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
.creator-statistics {
    margin-bottom: 24px;
}

.recent-articles-title {
    margin: 0 0 12px;
    font-size: 17px;
    font-weight: 650;
}
</style>
