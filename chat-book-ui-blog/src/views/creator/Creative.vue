<template>
    <div class="workspace-page">
        <h1 class="activity-title">数据统计</h1>
        <div class="creator-statistics">
            <p v-if="dashboardLoading" class="activity-state" role="status">正在加载数据统计…</p>
            <div v-else-if="dashboardFailed" class="activity-state" role="alert">
                <p>数据统计暂不可用</p>
                <button type="button" class="activity-action" @click="fetchDashboard">重试</button>
            </div>
            <CreatorDashboard v-else-if="dashboard" :dashboard="dashboard" />
        </div>

        <!-- 文章列表卡片 -->
        <section aria-labelledby="recent-articles-title">
            <h2 id="recent-articles-title" class="recent-articles-title">近期文章</h2>

            <p v-if="loading" class="activity-state" role="status">正在加载文章…</p>
            <div v-else-if="failed" class="activity-state" role="alert">
                <p>文章加载失败</p>
                <button class="activity-action" type="button" @click="fetchArticles">重试</button>
            </div>
            <div v-else-if="articles.length" class="article-list c-creator-list">
                <div v-for="article in articles" :key="article.id" class="article-card c-creator-card">
                    <div class="article-main c-creator-card__main">
                        <h3 class="article-title c-creator-card__title">{{ article.title }}</h3>
                        <p class="article-summary c-creator-card__summary">{{ article.abstractText }}</p>
                        <div class="article-meta c-creator-card__meta">
                            <span class="date c-creator-card__date">{{ formatDate(article.createTime) }}</span>
                        </div>
                    </div>

                    <div class="article-stats c-creator-card__stats">
                        <div class="stat-item c-creator-card__stat" title="阅读量">
                            <UiIcon class="stat-icon c-creator-card__stat-icon">
                                <View />
                            </UiIcon>
                            <span class="stat-value c-creator-card__stat-value">{{ formatNumber(article.viewCount) }}</span>
                            <span class="stat-label c-creator-card__stat-label">阅读</span>
                        </div>
                        <div class="stat-item c-creator-card__stat" title="评论量">
                            <UiIcon class="stat-icon c-creator-card__stat-icon">
                                <ChatDotSquare />
                            </UiIcon>
                            <span class="stat-value c-creator-card__stat-value">{{ formatNumber(article.commentCount) }}</span>
                            <span class="stat-label c-creator-card__stat-label">评论</span>
                        </div>
                        <div class="stat-item c-creator-card__stat" title="点赞数">
                            <UiIcon class="stat-icon c-creator-card__stat-icon">
                                <Star />
                            </UiIcon>
                            <span class="stat-value c-creator-card__stat-value">{{ formatNumber(article.praiseCount) }}</span>
                            <span class="stat-label c-creator-card__stat-label">点赞</span>
                        </div>
                        <div class="stat-item c-creator-card__stat" title="收藏数">
                            <UiIcon class="stat-icon c-creator-card__stat-icon">
                                <Collection />
                            </UiIcon>
                            <span class="stat-value c-creator-card__stat-value">{{ formatNumber(article.collectCount) }}</span>
                            <span class="stat-label c-creator-card__stat-label">收藏</span>
                        </div>
                    </div>

                    <div class="card-actions c-creator-card__actions">
                        <UiButton link type="primary" @click="handleEdit(article)">编辑</UiButton>
                        <UiButton link type="danger" @click="handleDelete(article)">删除</UiButton>
                    </div>
                </div>
            </div>
            <p v-else class="activity-state" role="status">暂无文章</p>

            <div class="activity-page-control" v-if="totalArticles > pageSize">
                <UiPagination :total="totalArticles" :page-size="pageSize"
                    :current-page="currentPage" :disabled="loading" @update:current-page="handlePageChange" />
            </div>
        </section>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import CreatorDashboard from './components/CreatorDashboard.vue';
import { useCreativeLogic, useCreativeFormatter } from './_hooks/useCreativeLogic.js';
import { Eye as View, MessageSquareMore as ChatDotSquare, Star, BookOpen as Collection } from '@/components/ui/icons.js';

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
    handleDelete
} = useCreativeLogic();

const {
    formatNumber,
    formatDate
} = useCreativeFormatter();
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
