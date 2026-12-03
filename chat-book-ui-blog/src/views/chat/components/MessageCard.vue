<template>
    <li v-if="isFollowNotification" class="follow-notice c-glass-panel">
        <div>
            <RouterLink :to="{ name: 'PublicProfile', params: { userId: message.senderId } }">
                {{ message.senderName || '用户 ' + message.senderId }}
            </RouterLink>
            <span>{{ message.actionType === 'MUTUAL_FOLLOW' ? ' 回关了你，你们已成为好友' : ' 关注了你' }}</span>
        </div>
        <time v-if="message.createTime" :datetime="message.createTime.replace(' ', 'T')">
            {{ message.createTime.slice(0, 16).replace('T', ' ') }}
        </time>
    </li>
    <ArticleListCard v-else :post="post">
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
const isFollowNotification = computed(() => ['FOLLOW', 'MUTUAL_FOLLOW'].includes(props.message.actionType));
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

<style scoped>
.follow-notice { padding: 16px 18px; overflow-wrap: anywhere; }
.follow-notice a { color: var(--color-primary); font-weight: 650; }
.follow-notice time { display: block; margin-top: 6px; color: var(--text-color-secondary); font-size: 12px; }
</style>
