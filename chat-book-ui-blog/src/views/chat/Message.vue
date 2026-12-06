<template>
    <div class="workspace-page">
        <h1 class="activity-title">通知</h1>
        <UiTabs v-model="activeTab" :tabs="tabs" class="notification-tabs">
            <template v-for="tab in tabs" :key="tab.name" #[tab.name]>
                <template v-if="activeTab === tab.name">
                    <UiRequestState v-if="loading" state="loading" message="正在加载通知…" />
                    <template v-else>
                        <UiRequestState v-if="activeTabFailed" state="error"
                            :message="visibleMessages.length ? '部分通知加载失败' : '通知加载失败'" @retry="loadNotifications" />
                        <ul v-if="visibleMessages.length" class="activity-list" :aria-label="`${tab.label}通知`">
                            <MessageCard v-for="message in visibleMessages" :key="message.id + ':' + message.actionType"
                                :message="message" :following="followUpdates.get(message.senderId) ?? message.following ?? null"
                                :follow-pending="pendingFollows.has(message.senderId)"
                                :follow-failed="failedFollows.has(message.senderId)" @toggle-follow="toggleFollow(message)" />
                        </ul>
                        <UiRequestState v-else-if="!activeTabFailed" :message="tab.empty" />
                    </template>
                </template>
            </template>
        </UiTabs>
    </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import UiTabs from '@/components/ui/UiTabs.vue';
import { getNotifications } from '@/views/article/_domain/interaction.js';
import { getArticleModerationNotices } from '@/views/article/_domain/article.js';
import { followUser, getFollowNotifications, unfollowUser } from '@/views/user/_domain/user.js';
import MessageCard from './components/MessageCard.vue';

const tabs = [
    { name: 'all', label: '全部', empty: '暂无通知' },
    { name: 'comments', label: '评论', empty: '暂无评论通知', actions: ['COMMENT'] },
    { name: 'likes', label: '点赞', empty: '暂无点赞通知', actions: ['PRAISE'] },
    { name: 'favorites', label: '收藏', empty: '暂无收藏通知', actions: ['COLLECT'] },
    { name: 'follows', label: '关注', empty: '暂无关注通知', actions: ['FOLLOW', 'MUTUAL_FOLLOW'] },
    { name: 'views', label: '浏览', empty: '暂无浏览通知', actions: ['BROWSE'] },
    { name: 'moderation', label: '内容治理', empty: '暂无内容治理通知', actions: [
        'ARTICLE_SUSPENDED', 'ARTICLE_RESTORED', 'ARTICLE_REVIEW_APPROVED', 'ARTICLE_REVIEW_REJECTED',
        'ARTICLE_REVISION_APPROVED', 'ARTICLE_REVISION_REJECTED'
    ] }
];
const activeTab = ref('all');
const messages = ref([]);
const loading = ref(true);
const articleFailed = ref(false);
const followFailed = ref(false);
const moderationFailed = ref(false);
const followUpdates = reactive(new Map());
const pendingFollows = reactive(new Set());
const failedFollows = reactive(new Set());

const visibleMessages = computed(() => {
    const actions = tabs.find(tab => tab.name === activeTab.value)?.actions;
    return actions ? messages.value.filter(message => actions.includes(message.actionType)) : messages.value;
});
const activeTabFailed = computed(() => {
    if (activeTab.value === 'all') return articleFailed.value || followFailed.value || moderationFailed.value;
    if (activeTab.value === 'moderation') return moderationFailed.value;
    return activeTab.value === 'follows' ? followFailed.value : articleFailed.value;
});

async function loadNotifications() {
    loading.value = true;
    try {
        const [articleResult, followResult, moderationResult] = await Promise.allSettled([
            getNotifications(), getFollowNotifications(), getArticleModerationNotices()
        ]);
        const articles = notificationList(articleResult);
        const follows = notificationList(followResult);
        const moderation = notificationList(moderationResult);
        articleFailed.value = articles === null;
        followFailed.value = follows === null;
        moderationFailed.value = moderation === null;
        messages.value = [...(articles ?? []), ...(follows ?? []), ...(moderation ?? [])]
            .sort((first, second) => notificationTime(second).localeCompare(notificationTime(first)));
    } finally {
        loading.value = false;
    }
}

async function toggleFollow(message) {
    const userId = message.senderId;
    const following = followUpdates.get(userId) ?? message.following;
    if (userId == null || typeof following !== 'boolean' || pendingFollows.has(userId)) return;

    pendingFollows.add(userId);
    failedFollows.delete(userId);
    try {
        const update = following ? unfollowUser : followUser;
        await update(userId);
        followUpdates.set(userId, !following);
    } catch {
        failedFollows.add(userId);
    } finally {
        pendingFollows.delete(userId);
    }
}

function notificationList(result) {
    if (result.status === 'rejected') return null;
    if (result.value == null) return [];
    return Array.isArray(result.value) ? result.value : null;
}

function notificationTime(message) {
    return (message.createTime || '').replace('T', ' ');
}

onMounted(loadNotifications);
</script>

<style scoped>
.notification-tabs :deep(.ui-tabs__list) {
    flex-wrap: wrap;
    gap: 0 clamp(8px, 2vw, 22px);
}

.notification-tabs :deep([role="tab"]) { cursor: pointer; }
.notification-tabs :deep([aria-selected="true"]) { font-weight: 650; }
</style>
