<template>
    <header class="article-header">
        <RouterLink v-if="board" class="article-board-link" :to="boardLocation(board)">{{ board.title }}</RouterLink>
        <h1 class="article-title">{{ article.title }}</h1>
        <div v-if="metaBadges.length > 0" class="article-badges">
            <span v-for="badge in metaBadges" :key="badge" class="article-badge">{{ badge }}</span>
        </div>

        <ArticleAuthor v-if="article.title" :key="article.userId" :article="article" />
    </header>
</template>

<script setup>
import { computed } from 'vue';
import { RouterLink } from 'vue-router';
import { ARTICLE_TYPE_NAMES, CREATION_STATEMENT_NAMES } from '@/constants';
import ArticleAuthor from './ArticleAuthor.vue';
import { boardForCategory, boardLocation } from '../_domain/boards.js';

const props = defineProps({
    article: { type: Object, default: () => ({}) }
});

const board = computed(() => boardForCategory(props.article?.category));

const metaBadges = computed(() => {
    const badges = [];

    if (props.article?.articleType && ARTICLE_TYPE_NAMES[props.article.articleType]) {
        badges.push(ARTICLE_TYPE_NAMES[props.article.articleType]);
    }

    const statements = Array.isArray(props.article?.creationStatements)
        ? props.article.creationStatements
        : [];
    statements.forEach((statement) => {
        if (CREATION_STATEMENT_NAMES[statement]) {
            badges.push(CREATION_STATEMENT_NAMES[statement]);
        }
    });

    return badges;
});
</script>

<style scoped>
.article-board-link {
    display: inline-block;
    margin-bottom: var(--space-3);
    padding: 4px 10px;
    border-radius: var(--border-radius-base);
    background: color-mix(in srgb, var(--color-primary) 8%, transparent);
    color: var(--color-primary);
    text-decoration: none;
    font-size: 13px;
    font-weight: 600;
}

.article-board-link:hover {
    color: var(--article-title-color);
    text-decoration: underline;
}

.article-badges {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    margin: 0 0 var(--space-4);
}

.article-badge {
    display: inline-flex;
    align-items: center;
    padding: 6px 12px;
    border-radius: 999px;
    background: rgba(var(--color-success-rgb, 16, 185, 129), 0.08);
    color: var(--color-success);
    font-size: 12px;
    font-weight: 600;
}
</style>
