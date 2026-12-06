<template>
    <div class="workspace-page reader-topics">
        <h1 class="activity-title">主题关注</h1>
        <UiRequestState v-if="loading" state="loading" message="正在加载主题…" />
        <UiRequestState v-else-if="loadFailed" state="error" message="主题加载失败" @retry="loadTopics" />
        <UiRequestState v-else-if="!topics.length" message="暂无可关注的主题" />
        <ul v-else class="activity-list reader-topics__list" aria-label="可关注的主题">
            <li v-for="topic in topics" :key="topic.id" class="reader-topics__row">
                <div class="reader-topics__details">
                    <h2>{{ topic.name }}</h2>
                    <p v-if="topic.description">{{ topic.description }}</p>
                    <p v-if="failedTopics.has(topic.id)" role="alert">保存失败，请重试</p>
                </div>
                <UiButton class="reader-topics__action" size="small" :type="topic.followed ? undefined : 'primary'"
                    :loading="savingTopics.has(topic.id)" :aria-label="`${topic.followed ? '取消关注' : '关注'} ${topic.name}`"
                    @click="toggleFollow(topic)">
                    {{ topic.followed ? '取消关注' : '关注' }}
                </UiButton>
            </li>
        </ul>
    </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { getReaderTopicOptions, setReaderTopicFollowed } from './_domain/readerTopics.js';

const topics = ref([]);
const loading = ref(true);
const loadFailed = ref(false);
const savingTopics = reactive(new Set());
const failedTopics = reactive(new Set());

async function loadTopics() {
    loading.value = true;
    loadFailed.value = false;
    try {
        const options = await getReaderTopicOptions();
        if (!Array.isArray(options)) throw new Error('主题列表响应格式无效');
        topics.value = options;
    } catch {
        loadFailed.value = true;
    } finally {
        loading.value = false;
    }
}

async function toggleFollow(topic) {
    if (savingTopics.has(topic.id)) return;
    const followed = !topic.followed;
    savingTopics.add(topic.id);
    failedTopics.delete(topic.id);
    try {
        await setReaderTopicFollowed(topic.id, followed);
        topic.followed = followed;
    } catch {
        failedTopics.add(topic.id);
    } finally {
        savingTopics.delete(topic.id);
    }
}

onMounted(loadTopics);
</script>

<style scoped>
.reader-topics__list {
    gap: 0;
}

.reader-topics__row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 16px;
    padding: 14px 0;
    border-bottom: 1px solid var(--border-color-base);
}

.reader-topics__details {
    min-width: 0;
    overflow-wrap: anywhere;
}

.reader-topics__details h2 {
    margin: 0;
    font-size: 16px;
}

.reader-topics__details p {
    margin: 4px 0 0;
    font-size: 13px;
    color: var(--text-color-secondary);
}

.reader-topics__action {
    flex: none;
}
</style>
