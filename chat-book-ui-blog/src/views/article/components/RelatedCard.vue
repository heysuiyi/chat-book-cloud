<template>
    <div class="related-articles-card c-solid-panel c-solid-panel--compact">
        <h3 class="card-title c-panel-title c-panel-title--compact">相关推荐</h3>
        <ul class="article-list" v-if="relatedArticles.length > 0">
            <li v-for="article in relatedArticles" :key="article.id" class="article-item">
                <RouterLink class="related-article-link"
                    :to="{ name: 'Article', params: { id: article.id } }">
                    {{ article.title }}
                </RouterLink>
            </li>
        </ul>
        <div v-else class="empty-state c-article-rank-card__empty c-empty-panel c-empty-panel--plain c-empty-panel--compact">
            <span>暂无相关推荐</span>
        </div>
    </div>
</template>

<script setup>
import { onMounted, toRef } from "vue";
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
