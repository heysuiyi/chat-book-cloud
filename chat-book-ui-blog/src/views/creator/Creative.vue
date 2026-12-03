<template>
    <div class="workspace-page">
        <h1 class="activity-title">数据统计</h1>
        <section class="creator-agent-entry">
            <div class="creator-agent-entry__content">
                <span class="creator-agent-entry__eyebrow">MVP 已就绪</span>
                <h2 class="creator-agent-entry__title">先和 Agent 把问题聊透，再把讨论沉淀成初稿</h2>
                <p class="creator-agent-entry__text">
                    Agent Studio 负责主题讨论、知识点扩展和观点校验；正式编辑器负责承接流式初稿、继续润色、排版和发布。
                </p>
            </div>

            <div class="creator-agent-entry__actions">
                <UiButton class="creator-agent-entry__button" type="primary" @click="handleOpenAgent">
                    开始思考共创
                </UiButton>
                <span class="creator-agent-entry__hint">适合先讨论主题、结构和读者定位，再落成稿</span>
            </div>
        </section>

        <!-- 数据展示卡片 (Reserved) -->
        <!-- <div class="data-cards">
            <UserDataCard/>
        </div> -->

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
    handleOpenAgent,
    handleEdit,
    handleDelete
} = useCreativeLogic();

const {
    formatNumber,
    formatDate
} = useCreativeFormatter();
</script>

<style scoped>
.creator-agent-entry {
    display: grid;
    grid-template-columns: minmax(0, 1.4fr) auto;
    gap: 24px;
    align-items: center;
    margin-bottom: 24px;
    padding: 28px 30px;
    border-radius: 12px;
    background: var(--activity-card);
}

.creator-agent-entry__eyebrow {
    display: inline-flex;
    align-items: center;
    min-height: 28px;
    padding: 0 12px;
    border-radius: 999px;
    background: var(--activity-tint);
    color: var(--color-primary-active);
    font-size: 12px;
    font-weight: 700;
    letter-spacing: 0.12em;
    text-transform: uppercase;
}

.creator-agent-entry__title {
    margin: 14px 0 10px;
    color: var(--text-color-primary);
    font-size: 28px;
    line-height: 1.15;
    letter-spacing: -0.04em;
}

.creator-agent-entry__text,
.creator-agent-entry__hint {
    margin: 0;
    color: var(--text-color-secondary);
    font-size: 14px;
    line-height: 1.8;
}

.creator-agent-entry__actions {
    display: flex;
    flex-direction: column;
    align-items: flex-end;
    gap: 12px;
}

.creator-agent-entry__button {
    min-width: 156px;
    border-radius: 8px;
    font-weight: 600;
}

.recent-articles-title {
    margin: 0 0 12px;
    font-size: 17px;
    font-weight: 650;
}

@media (max-width: 900px) {
    .creator-agent-entry {
        grid-template-columns: 1fr;
        padding: 24px;
    }

    .creator-agent-entry__actions {
        align-items: stretch;
    }
}
</style>
