<template>
    <div :class="{ 'workspace-page': !embedded }">
        <h1 v-if="!embedded" class="activity-title">浏览历史</h1>

        <ul v-if="posts.length" class="activity-list" aria-label="最近浏览的文章">
            <ArticleListCard v-for="post in posts" :key="post.id" :post="post" date-label="发布于 " />
        </ul>

        <UiRequestState v-if="loading" state="loading" message="正在加载浏览历史…" />
        <UiRequestState v-else-if="failed" state="error" message="浏览历史加载失败" @retry="loadHistory" />
        <UiRequestState v-else-if="finished && !posts.length" message="暂无浏览历史" />
        <button v-else-if="!finished" class="activity-action activity-more" type="button"
            @click="loadHistory">{{ posts.length ? '加载更多' : '继续查找更早的记录' }}</button>
        <div ref="sentinel" class="activity-sentinel" aria-hidden="true"></div>
    </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { getHistory } from '@/views/article/_domain/interaction.js';

const posts = ref([]);
defineProps({ embedded: Boolean });
const loading = ref(false);
const failed = ref(false);
const finished = ref(false);
const sentinel = ref(null);
const pageSize = 10;
const maxPagesPerLoad = 3;
let page = 1;
let observer;
let unmounted = false;

async function loadHistory() {
    if (loading.value || finished.value) return;
    loading.value = true;
    failed.value = false;
    try {
        const seen = new Set(posts.value.map(post => post.id));
        for (let attempt = 0; attempt < maxPagesPerLoad && !finished.value; attempt++) {
            const result = await getHistory(page, pageSize);
            if (unmounted) return;
            if (!Array.isArray(result?.items) || typeof result.hasMore !== 'boolean') {
                throw new Error('浏览历史响应格式无效');
            }
            const newPosts = result.items.filter(post => {
                if (seen.has(post.id)) return false;
                seen.add(post.id);
                return true;
            });
            page++;
            finished.value = !result.hasMore;
            if (newPosts.length) {
                posts.value = [...posts.value, ...newPosts];
                break;
            }
        }
    } catch {
        if (!unmounted) failed.value = true;
    } finally {
        if (!unmounted) loading.value = false;
    }
}

onMounted(() => {
    loadHistory();
    if (typeof IntersectionObserver !== 'function') return;
    observer = new IntersectionObserver(([entry]) => {
        if (entry.isIntersecting && !failed.value) loadHistory();
    }, { rootMargin: '100px' });
    observer.observe(sentinel.value);
});

onUnmounted(() => {
    unmounted = true;
    observer?.disconnect();
});
</script>
