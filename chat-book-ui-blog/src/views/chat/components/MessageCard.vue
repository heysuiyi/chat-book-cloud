<template>
    <ArticleListCard :post="post">
        <template #meta>
            <span>{{ message.senderName || '有用户' }}{{ actionLabel }}</span>
            <time v-if="message.createTime" :datetime="message.createTime.replace(' ', 'T')">
                {{ message.createTime.slice(0, 16).replace('T', ' ') }}
            </time>
        </template>
    </ArticleListCard>
</template>

<script setup>
import { computed } from 'vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';

const props = defineProps({ message: { type: Object, required: true } });
const actions = {
    PRAISE: '点赞了你的文章',
    COLLECT: '收藏了你的文章',
    COMMENT: '评论了你的文章',
    BROWSE: '浏览了你的文章'
};
const actionLabel = computed(() => actions[props.message.actionType] || '与你的文章互动了');
const post = computed(() => ({
    id: props.message.articleId || undefined,
    title: props.message.articleTitle || '文章标题不可用'
}));
</script>
