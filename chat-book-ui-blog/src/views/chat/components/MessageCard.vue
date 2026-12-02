<template>
    <component :is="message.articleId ? RouterLink : 'div'" class="activity-card" v-bind="destination">
        <span class="activity-icon" aria-hidden="true"><el-icon><component :is="action.icon" /></el-icon></span>
        <span>
            <span class="activity-card-title">{{ message.articleTitle || '文章标题不可用' }}</span>
            <span class="activity-meta">
                <span>{{ message.senderId ? '用户 ' + message.senderId + ' ' : '有用户' }}{{ action.label }}</span>
                <time v-if="message.createTime" :datetime="message.createTime.replace(' ', 'T')">{{ message.createTime.slice(0, 16) }}</time>
            </span>
        </span>
        <el-icon v-if="message.articleId" class="activity-arrow" aria-hidden="true"><ArrowRight /></el-icon>
    </component>
</template>

<script setup>
import { computed } from 'vue';
import { RouterLink } from 'vue-router';
import { ArrowRight, Bell, ChatDotRound, CollectionTag, Star, View } from '@element-plus/icons-vue';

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
