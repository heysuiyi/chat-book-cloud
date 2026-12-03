<template>
    <div class="workspace-page">
        <h1 class="activity-title">内容管理</h1>
        <ul v-if="articles.length" class="activity-list" aria-label="已发布文章">
            <ArticleListCard v-for="article in articles" :key="article.id" :post="article" detailed>
                <template #actions>
                    <RouterLink class="activity-action" :to="{ name: 'Edit', params: { id: article.id } }"
                        :aria-label="`编辑 ${article.title}`">编辑</RouterLink>
                </template>
            </ArticleListCard>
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
import { onMounted } from 'vue';
import ArticleListCard from './components/ArticleListCard.vue';
import { useContentLogic } from './_hooks/useContentLogic.js';

const { articles, loading, failed, noMoreArticles, fetchArticles } = useContentLogic();
onMounted(fetchArticles);
</script>
