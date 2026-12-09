<template>
    <details>
        <summary>网页搜索</summary>
        <form @submit.prevent="search">
            <input v-model.trim="query" aria-label="公开检索词" placeholder="仅发送这里填写的公开检索词" maxlength="200" required>
            <button :disabled="busy || !query">搜索</button>
        </form>
        <p role="status">{{ status }}</p>
        <ul v-if="hits.length">
            <li v-for="(hit, index) in hits" :key="index">
                <a :href="hit.url" target="_blank" rel="noopener noreferrer">{{ hit.title }}</a>
                <p>{{ hit.snippet }}</p>
                <button type="button" @click="$emit('cite', hit)">引用标题和链接</button>
            </li>
        </ul>
    </details>
</template>
<script setup>
import { ref } from 'vue';
import request from '@/utils/http.js';
const props = defineProps({ sessionId: Number });
defineEmits(['cite']);
const query = ref('');
const hits = ref([]);
const status = ref('');
const busy = ref(false);
async function search() {
    if (busy.value) return;
    busy.value = true;
    hits.value = [];
    status.value = '正在搜索…';
    try {
        hits.value = await request.post('/agent/tools/web-search', { sessionId: props.sessionId, query: query.value });
        status.value = hits.value.length ? '搜索摘要（未读取原文）' : '没有搜索结果';
    } catch (error) {
        status.value = error.response?.data?.msg || error.message;
    } finally {
        busy.value = false;
    }
}
</script>
<style scoped>
details[open] { max-height: 32vh; overflow: auto; }
</style>
