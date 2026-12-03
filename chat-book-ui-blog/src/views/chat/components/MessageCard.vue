<template>
    <component :is="message.articleId ? RouterLink : 'div'" class="activity-card" v-bind="destination">
        <span class="activity-icon" aria-hidden="true"><UiIcon><component :is="action.icon" /></UiIcon></span>
        <span>
            <span class="activity-card-title">{{ message.articleTitle || '文章标题不可用' }}</span>
            <span class="activity-meta">
                <span>{{ message.senderId ? '用户 ' + message.senderId + ' ' : '有用户' }}{{ action.label }}</span>
                <time v-if="message.createTime" :datetime="message.createTime.replace(' ', 'T')">{{ message.createTime.slice(0, 16) }}</time>
            </span>
        </span>
        <UiIcon v-if="message.articleId" class="activity-arrow" aria-hidden="true"><ArrowRight /></UiIcon>
    </component>
</template>

<script setup>
import { UiIcon } from '@/components/ui/primitives.js';
import { computed } from 'vue';
import { RouterLink } from 'vue-router';
import { ArrowRight, Bell, MessageCircleMore as ChatDotRound, Bookmark as CollectionTag, Star, Eye as View } from '@/components/ui/icons.js';

const props = defineProps({ message: { type: Object, required: true } });
const actions = {
    PRAISE: { label: '点赞了你的文章', icon: Star },
    COLLECT: { label: '收藏了你的文章', icon: CollectionTag },
    COMMENT: { label: '评论了你的文章', icon: ChatDotRound },
    BROWSE: { label: '浏览了你的文章', icon: View }
};
const action = computed(() => actions[props.message.actionType] || { label: '与你的文章互动了', icon: Bell });
const destination = computed(() => props.message.articleId
    ? { to: { name: 'Article', params: { id: props.message.articleId } } }
    : {});
</script>
