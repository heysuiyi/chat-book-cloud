<template>
    <div class="workspace-activity">
        <h1 class="activity-title">通知</h1>
        <p v-if="loading" class="activity-state" role="status">正在加载通知…</p>
        <div v-else-if="failed" class="activity-state" role="alert">
            <span>通知加载失败</span>
            <button class="activity-action" type="button" @click="loadNotifications">重试</button>
        </div>
        <ul v-else-if="messages.length" class="activity-list" aria-label="通知列表">
            <li v-for="message in messages" :key="message.id + ':' + message.actionType">
                <MessageCard :message="message" />
            </li>
        </ul>
        <p v-else class="activity-state">暂无通知</p>
    </div>
</template>

<script setup>
import { onMounted, ref } from 'vue';
import { getNotifications } from '@/views/article/_domain/interaction.js';
import MessageCard from './components/MessageCard.vue';

const messages = ref([]);
const loading = ref(false);
const failed = ref(false);

async function loadNotifications() {
    loading.value = true;
    failed.value = false;
    try {
        messages.value = await getNotifications() || [];
    } catch {
        failed.value = true;
    } finally {
        loading.value = false;
    }
}

onMounted(loadNotifications);
</script>
