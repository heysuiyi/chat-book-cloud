<template>
    <div class="workspace-page">
        <h1 class="activity-title">内容管理</h1>
        <ul v-if="articles.length" class="activity-list" aria-label="我的文章">
            <ArticleListCard v-for="article in articles" :key="article.id" :post="article" detailed title-link-only>
                <template #meta><ArticleManagementStatus :key="article.moderationId" :article="article" @review-requested="fetchArticles" /></template>
                <template #actions>
                    <RouterLink v-if="!article.moderationId && article.status !== 1" class="activity-action" :to="{ name: 'Edit', params: { id: article.id } }"
                        :aria-label="`编辑 ${article.title}`">编辑</RouterLink>
                    <UiButton v-if="article.status === 2" link @click="handleUnpublish(article)">撤回</UiButton>
                    <UiButton v-if="article.status === 3 && !article.moderationId" link @click="handleRepublish(article)">重新发布</UiButton>
                </template>
            </ArticleListCard>
        </ul>
        <UiRequestState v-if="loading" state="loading" message="正在加载文章…" />
        <UiRequestState v-else-if="failed" state="error" message="文章加载失败" @retry="fetchArticles" />
        <UiRequestState v-else-if="!articles.length" message="暂无文章" />
        <div v-if="totalArticles > pageSize" class="activity-page-control">
            <UiPagination label="我的文章分页" :total="totalArticles" :page-size="pageSize"
                :current-page="currentPage" :disabled="loading" @update:current-page="handlePageChange" />
        </div>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { useCreativeLogic } from '@/views/creator/_hooks/useCreativeLogic.js';
import ArticleListCard from './components/ArticleListCard.vue';
import ArticleManagementStatus from './components/ArticleManagementStatus.vue';
const { articles, loading, failed, fetchArticles, totalArticles, pageSize, currentPage,
    handlePageChange, handleUnpublish, handleRepublish } = useCreativeLogic({ withDashboard: false });
</script>
