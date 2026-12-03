<template>
    <div class="workspace-page">
        <h1 class="activity-title">通知</h1>
        <p v-if="loading" class="activity-state" role="status">正在加载通知…</p>
        <template v-else>
            <div v-if="failed" class="activity-state" role="alert">
                <span>{{ messages.length ? '部分通知加载失败' : '通知加载失败' }}</span>
                <button class="activity-action" type="button" @click="loadNotifications">重试</button>
            </div>
            <ul v-if="messages.length" class="activity-list" aria-label="通知列表">
                <MessageCard v-for="message in messages" :key="message.id + ':' + message.actionType"
                    :message="message" />
            </ul>
            <p v-else-if="!failed" class="activity-state">暂无通知</p>
        </template>
    </div>
</template>

<script setup>
import { onMounted, ref } from 'vue';
import { getNotifications } from '@/views/article/_domain/interaction.js';
import { getFollowNotifications } from '@/views/user/_domain/user.js';
import MessageCard from './components/MessageCard.vue';

const messages = ref([]);
const loading = ref(false);
const failed = ref(false);

async function loadNotifications() {
    loading.value = true;
    failed.value = false;
    try {
        const results = await Promise.allSettled([getNotifications(), getFollowNotifications()]);
        failed.value = results.some(result => result.status === 'rejected');
        messages.value = results
            .flatMap(result => result.status === 'fulfilled' ? result.value || [] : [])
            .sort((first, second) => notificationTime(second).localeCompare(notificationTime(first)));
    } finally {
        loading.value = false;
    }
}

function notificationTime(message) {
    return (message.createTime || '').replace('T', ' ');
}

onMounted(loadNotifications);
</script>
