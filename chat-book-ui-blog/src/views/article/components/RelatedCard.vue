<template>
    <div class="related-articles-card c-solid-panel c-solid-panel--compact">
        <h3 class="card-title c-panel-title c-panel-title--compact">相关推荐</h3>
        <ul v-if="relatedArticles.length" class="activity-list" aria-label="相关推荐">
            <ArticleListCard v-for="article in relatedArticles" :key="article.id" :post="article" heading="h4" />
        </ul>
        <div v-else class="empty-state c-article-rank-card__empty c-empty-panel c-empty-panel--plain c-empty-panel--compact">
            <span>暂无相关推荐</span>
        </div>
    </div>
</template>

<script setup>
import { onMounted, toRef } from "vue";
import ArticleListCard from './ArticleListCard.vue';
import { useRelatedCard } from "../_hooks/useRelatedCard.js";

const props = defineProps({
    articleId: {
        type: [Number, String],
        required: true
    }
});

const articleIdRef = toRef(props, 'articleId');
const { relatedArticles, queryRelatedRequest } = useRelatedCard(articleIdRef);

onMounted(() => {
    queryRelatedRequest();
});
</script>
