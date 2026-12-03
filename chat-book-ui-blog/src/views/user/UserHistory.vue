<template>
    <div class="workspace-page">
        <h1 class="activity-title">浏览历史</h1>

        <ul v-if="posts.length" class="activity-list" aria-label="最近浏览的文章">
            <li v-for="{ post, board } in rows" :key="post.id">
                <RouterLink class="activity-card" :to="{ name: 'Article', params: { id: post.id } }">
                    <span class="activity-icon" aria-hidden="true"><UiIcon><Document /></UiIcon></span>
                    <span>
                        <span class="activity-card-title">{{ post.title }}</span>
                        <span v-if="board || post.userName || post.createTime" class="activity-meta">
                            <span v-if="board" class="activity-category">{{ board.title }}</span>
                            <span v-if="post.userName">{{ post.userName }}</span>
                            <time v-if="post.createTime" :datetime="post.createTime.slice(0, 10)">发布于 {{ post.createTime.slice(0, 10) }}</time>
                        </span>
                    </span>
                    <UiIcon class="activity-arrow" aria-hidden="true"><ArrowRight /></UiIcon>
                </RouterLink>
            </li>
        </ul>

        <p v-if="loading" class="activity-state" role="status">正在加载浏览历史…</p>
        <div v-else-if="failed" class="activity-state" role="alert">
            <span>浏览历史加载失败</span>
            <button class="activity-action" type="button" @click="loadHistory">重试</button>
        </div>
        <p v-else-if="finished && !posts.length" class="activity-state">暂无浏览历史</p>
        <button v-else-if="posts.length && !finished" class="activity-action activity-more" type="button"
            @click="loadHistory">加载更多</button>
        <div ref="sentinel" class="activity-sentinel" aria-hidden="true"></div>
    </div>
</template>

<script setup>
import { UiIcon } from '@/components/ui/primitives.js';
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ArrowRight, FileText as Document } from '@/components/ui/icons.js';
import { getHistory } from '@/views/article/_domain/interaction.js';
import { boardForCategory } from '@/views/article/_domain/boards.js';

const posts = ref([]);
const rows = computed(() => posts.value.map(post => ({ post, board: boardForCategory(post.category) })));
const loading = ref(false);
const failed = ref(false);
const finished = ref(false);
const sentinel = ref(null);
const pageSize = 10;
let page = 1;
let observer;

async function loadHistory() {
    if (loading.value || finished.value) return;
    loading.value = true;
    failed.value = false;
    try {
        const result = await getHistory(page, pageSize);
        if (!result?.length) {
            finished.value = true;
            return;
        }
        const seen = new Set(posts.value.map(post => post.id));
        posts.value = [...posts.value, ...result.filter(post => !seen.has(post.id))];
        page++;
    } catch {
        failed.value = true;
    } finally {
        loading.value = false;
    }
}

onMounted(() => {
    loadHistory();
    observer = new IntersectionObserver(([entry]) => {
        if (entry.isIntersecting && !failed.value) loadHistory();
    }, { rootMargin: '100px' });
    observer.observe(sentinel.value);
});

onUnmounted(() => observer?.disconnect());
</script>
