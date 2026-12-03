<template>
    <div class="workspace-page">
        <h1 class="activity-title">内容管理</h1>
        <ul v-if="articles.length" class="activity-list" aria-label="已发布文章">
            <li v-for="article in articles" :key="article.id" class="activity-card activity-card--managed">
                <span class="activity-icon" aria-hidden="true"><UiIcon><Document /></UiIcon></span>
                <div>
                    <RouterLink class="activity-card-title managed-article-title"
                        :to="{ name: 'Article', params: { id: article.id } }">{{ article.title }}</RouterLink>
                    <p v-if="article.abstractText" class="activity-meta">{{ article.abstractText }}</p>
                    <p class="activity-meta">
                        <span v-if="article.userName">{{ article.userName }}</span>
                        <span v-if="article.createTime">发布于 {{ article.createTime.slice(0, 10) }}</span>
                        <span v-if="article.viewCount != null">{{ article.viewCount }} 阅读</span>
                        <span v-if="article.commentCount != null">{{ article.commentCount }} 评论</span>
                        <span v-if="article.collectCount != null">{{ article.collectCount }} 收藏</span>
                        <span v-if="article.praiseCount != null">{{ article.praiseCount }} 点赞</span>
                    </p>
                </div>
                <div class="activity-card-actions">
                    <RouterLink class="activity-action" :to="{ name: 'Edit', params: { id: article.id } }">编辑</RouterLink>
                </div>
            </li>
        </ul>
        <p v-if="loading" class="activity-state" role="status">正在加载文章…</p>
        <div v-else-if="failed" class="activity-state" role="alert">
            <p>文章加载失败</p>
            <button class="activity-action" type="button" @click="fetchArticles">重试</button>
        </div>
        <p v-else-if="!articles.length" class="activity-state" role="status">暂无已发布文章</p>
        <div v-else-if="!noMoreArticles" class="activity-page-control">
            <button class="activity-action" type="button" @click="fetchArticles">加载更多</button>
        </div>
    </div>
</template>

<script setup>
import { UiIcon } from '@/components/ui/primitives.js';
import { onMounted } from 'vue';
import { FileText as Document } from '@/components/ui/icons.js';
import { useContentLogic } from './_hooks/useContentLogic.js';

const { articles, loading, failed, noMoreArticles, fetchArticles } = useContentLogic();
onMounted(fetchArticles);
</script>

<style scoped>
.managed-article-title {
    color: inherit;
    text-decoration: none;
}
.managed-article-title:hover { color: var(--color-primary-hover); }
</style>
