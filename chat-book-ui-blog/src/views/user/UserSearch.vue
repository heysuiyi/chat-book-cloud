<template>
    <div class="workspace-page">
        <header class="people-header">
            <h1 class="activity-title">查找用户</h1>
            <RouterLink class="activity-action" :to="{ name: 'Chat' }">返回聊天</RouterLink>
        </header>
        <form class="people-search" role="search" @submit.prevent="submitSearch">
            <UiInput v-model="keyword" maxlength="64" aria-label="用户名或用户 ID" placeholder="输入用户名或用户 ID" />
            <UiButton type="primary" native-type="submit" :disabled="!keyword.trim()">搜索</UiButton>
        </form>
        <p v-if="loading" class="activity-state" role="status">正在查找用户…</p>
        <div v-else-if="failed" class="activity-state" role="alert">
            <span>用户搜索失败</span>
            <button class="activity-action" type="button" @click="loadUsers">重试</button>
        </div>
        <template v-else-if="users.length">
            <ul class="activity-list" aria-label="用户搜索结果">
                <li v-for="user in users" :key="user.userId">
                    <RouterLink class="people-result c-glass-panel"
                        :to="{ name: 'ChatPublicProfile', params: { userId: user.userId }, query: route.query }">
                        <UiAvatar :size="44" :src="user.photo">{{ user.username?.slice(0, 1) }}</UiAvatar>
                        <div class="people-result__text">
                            <strong>{{ user.username }}</strong>
                            <small>用户 ID {{ user.userId }}</small>
                            <p v-if="user.profile">{{ user.profile }}</p>
                        </div>
                    </RouterLink>
                </li>
            </ul>
        </template>
        <p v-else-if="submittedKeyword" class="activity-state">没有找到匹配的用户</p>
        <div v-if="!loading && !failed && (page > 1 || hasMore)" class="people-pager">
            <UiButton :disabled="page === 1" @click="goToPage(page - 1)">上一页</UiButton>
            <span>第 {{ page }} 页</span>
            <UiButton :disabled="!hasMore" @click="goToPage(page + 1)">下一页</UiButton>
        </div>
    </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { searchUsers } from './_domain/user.js';

const route = useRoute();
const router = useRouter();
const submittedKeyword = computed(() => typeof route.query.q === 'string' ? route.query.q.trim() : '');
const page = computed(() => Math.max(1, Math.min(2147483647, Math.trunc(Number(route.query.page)) || 1)));
const keyword = ref('');
const users = ref([]);
const hasMore = ref(false);
const loading = ref(false);
const failed = ref(false);
let requestId = 0;

async function loadUsers() {
    const currentRequest = ++requestId;
    users.value = [];
    hasMore.value = false;
    failed.value = false;
    loading.value = Boolean(submittedKeyword.value);
    if (!loading.value) return;
    try {
        const result = await searchUsers(submittedKeyword.value, page.value);
        if (currentRequest !== requestId) return;
        users.value = result.users;
        hasMore.value = result.hasMore;
    } catch {
        if (currentRequest === requestId) failed.value = true;
    } finally {
        if (currentRequest === requestId) loading.value = false;
    }
}

function goToPage(nextPage) {
    router.push({ name: 'UserSearch', query: { q: submittedKeyword.value, page: nextPage > 1 ? nextPage : undefined } });
}

function submitSearch() {
    const q = keyword.value.trim();
    if (!q) return;
    if (q === submittedKeyword.value && page.value === 1) {
        loadUsers();
    } else {
        router.push({ name: 'UserSearch', query: { q } });
    }
}

watch(submittedKeyword, (q) => { keyword.value = q; }, { immediate: true });
watch([submittedKeyword, page], loadUsers, { immediate: true });
</script>

<style scoped>
.people-header { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-bottom: 18px; }
.people-header h1 { flex: 1; margin: 0; }
.people-search { display: flex; gap: 8px; margin-bottom: 18px; }
.people-result { display: flex; align-items: flex-start; gap: 14px; padding: 16px; color: inherit; text-decoration: none; }
.people-result:hover strong { color: var(--color-primary); text-decoration: underline; }
.people-result__text { min-width: 0; overflow-wrap: anywhere; }
.people-result small { display: block; margin-top: 2px; color: var(--text-color-secondary); }
.people-result p { margin: 6px 0 0; }
.people-pager { display: flex; align-items: center; gap: 12px; margin-top: 16px; }
</style>
