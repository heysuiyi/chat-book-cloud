<template>
    <li v-if="isFollowNotification" class="follow-notice c-glass-panel">
        <div class="follow-notice__details">
            <div>
                <RouterLink :to="{ name: 'PublicProfile', params: { userId: message.senderId } }">{{ senderName }}</RouterLink>
                <span>{{ message.actionType === 'MUTUAL_FOLLOW' ? ' 回关了你，你们已成为好友' : ' 关注了你' }}</span>
            </div>
            <time v-if="message.createTime" :datetime="message.createTime.replace(' ', 'T')">
                {{ message.createTime.slice(0, 16).replace('T', ' ') }}
            </time>
        </div>
        <UiButton v-if="following !== null" class="follow-notice__action" type="primary" size="small"
            :plain="following" :loading="followPending" :aria-label="`${followLabel} ${senderName}`" @click="$emit('toggle-follow')">
            {{ followLabel }}
        </UiButton>
        <p v-if="followFailed" class="follow-notice__error" role="alert">关注状态更新失败，请重试</p>
    </li>
    <li v-else-if="isModerationNotification" class="moderation-notice c-glass-panel">
        <strong>{{ moderationTitle }}</strong>
        <p>《{{ message.articleTitle }}》</p>
        <p v-if="message.reason" class="moderation-notice__reason">{{ message.reason }}</p>
        <time v-if="message.createTime" :datetime="message.createTime.replace(' ', 'T')">
            {{ message.createTime.slice(0, 16).replace('T', ' ') }}
        </time>
        <RouterLink :to="{ name: 'Profile', query: { tab: 'articles' } }">查看我的文章</RouterLink>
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
import UiButton from '@/components/ui/UiButton.vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';

const props = defineProps({
    message: { type: Object, required: true },
    following: { type: Boolean, default: null },
    followPending: Boolean,
    followFailed: Boolean
});
defineEmits(['toggle-follow']);
const senderName = computed(() => props.message.senderName || `用户 ${props.message.senderId}`);
const followLabel = computed(() => props.following ? '取关' : '关注');
const isFollowNotification = computed(() => ['FOLLOW', 'MUTUAL_FOLLOW'].includes(props.message.actionType));
const moderationTitles = {
    ARTICLE_SUSPENDED: '文章已被治理下架',
    ARTICLE_RESTORED: '文章的治理下架已解除',
    ARTICLE_REVIEW_APPROVED: '复审通过，治理下架已解除',
    ARTICLE_REVIEW_REJECTED: '复审完成，维持治理下架',
    ARTICLE_REVISION_APPROVED: '修订稿审核通过',
    ARTICLE_REVISION_REJECTED: '修订稿未通过审核'
};
const moderationTitle = computed(() => moderationTitles[props.message.actionType]);
const isModerationNotification = computed(() => Boolean(moderationTitle.value));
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
.moderation-notice { padding: 16px 18px; overflow-wrap: anywhere; }
.moderation-notice p { margin: 6px 0; }
.moderation-notice__reason { white-space: pre-wrap; }
.moderation-notice time { margin-right: 12px; font-size: 12px; color: var(--text-color-secondary); }
.moderation-notice a { color: var(--color-primary); }
.follow-notice {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 6px 12px;
    padding: 16px 18px;
}
.follow-notice__details { overflow-wrap: anywhere; }
.follow-notice__action { min-width: 64px; white-space: nowrap; }
.follow-notice__error { grid-column: 1 / -1; margin: 0; color: var(--color-danger); font-size: 12px; }
.follow-notice a { color: var(--color-primary); font-weight: 650; }
.follow-notice time { display: block; margin-top: 6px; color: var(--text-color-secondary); font-size: 12px; }
</style>
