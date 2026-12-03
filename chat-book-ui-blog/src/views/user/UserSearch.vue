<template>
    <div class="people-pane">
        <header class="people-header">
            <h1>查找用户</h1>
            <RouterLink class="people-back" :to="{ name: 'Chat' }">
                <UiIcon aria-hidden="true"><ArrowLeft /></UiIcon>
                <span>返回聊天</span>
            </RouterLink>
        </header>
        <div class="people-content">
            <form class="people-search" role="search" aria-label="查找用户" @submit.prevent="submitSearch">
                <div class="people-search__controls">
                    <UiInput v-model="keyword" type="search" maxlength="64" aria-label="用户名或用户 ID"
                        aria-describedby="people-search-hint" placeholder="用户名或用户 ID">
                        <template #prefix><UiIcon><Search /></UiIcon></template>
                    </UiInput>
                    <UiButton class="people-search__submit" type="primary" native-type="submit"
                        :loading="loading" :disabled="!keyword.trim()">搜索</UiButton>
                </div>
                <p id="people-search-hint">用户名支持部分匹配，用户 ID 支持精确查找。</p>
            </form>

            <div v-if="loading" class="people-state" role="status">
                <p>正在查找用户…</p>
            </div>
            <div v-else-if="failed" class="people-state" role="alert">
                <p>用户搜索失败</p>
                <UiButton size="small" @click="loadUsers">重试</UiButton>
            </div>
            <section v-else-if="users.length" class="people-results" aria-labelledby="people-results-title">
                <h2 id="people-results-title">搜索结果</h2>
                <ul class="people-results__list">
                    <li v-for="user in users" :key="user.userId">
                        <RouterLink class="people-result"
                            :to="{ name: 'ChatPublicProfile', params: { userId: user.userId }, query: route.query }">
                            <UiAvatar :size="44" :src="user.photo">{{ user.username?.slice(0, 1) }}</UiAvatar>
                            <div class="people-result__text">
                                <strong>{{ user.username }}</strong>
                                <small>用户 ID {{ user.userId }}</small>
                                <p v-if="user.profile">{{ user.profile }}</p>
                            </div>
                            <UiIcon class="people-result__arrow" aria-hidden="true"><ArrowRight /></UiIcon>
                        </RouterLink>
                    </li>
                </ul>
            </section>
            <div v-else-if="submittedKeyword" class="people-state" role="status">
                <UiIcon class="people-state__icon" aria-hidden="true"><Search /></UiIcon>
                <h2>没有找到匹配的用户</h2>
                <p>检查用户名拼写，或试试用户 ID。</p>
            </div>
            <div v-else class="people-state">
                <UiIcon class="people-state__icon" aria-hidden="true"><UserRound /></UiIcon>
                <p>找到对方后，可以打开资料并关注。</p>
            </div>
            <nav v-if="!loading && !failed && (page > 1 || hasMore)" class="people-pager" aria-label="搜索结果分页">
                <UiButton :disabled="page === 1" @click="goToPage(page - 1)">上一页</UiButton>
                <span>第 {{ page }} 页</span>
                <UiButton :disabled="!hasMore" @click="goToPage(page + 1)">下一页</UiButton>
            </nav>
        </div>
    </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { ArrowLeft, ArrowRight, Search, UserRound } from '@/components/ui/icons.js';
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
    if (!q || loading.value) return;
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
.people-header {
    position: sticky;
    top: 0;
    z-index: 1;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    min-height: var(--workspace-toolbar-min-height);
    padding: var(--workspace-toolbar-padding-block) var(--chat-inset);
    border-bottom: 1px solid var(--chat-border);
    background: var(--bg-color-white);
}
.people-header h1 { margin: 0; font-size: 18px; line-height: 1.3; }
.people-back {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 7px 10px;
    border-radius: var(--border-radius-base);
    color: var(--text-color-regular);
    font-size: 13px;
    white-space: nowrap;
    text-decoration: none;
}
.people-back:hover { background: var(--chat-tint); color: var(--color-primary-active); }

.people-content {
    width: min(100%, 720px);
    margin-inline: auto;
    padding: clamp(20px, 4vw, 48px) var(--chat-inset) 36px;
}
.people-search {
    --control-height: 44px;
    padding: clamp(12px, 2.5vw, 20px);
    border: 1px solid var(--chat-border);
    border-radius: var(--border-radius-large);
    background: var(--bg-color-white);
}
.people-search__controls { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; }
.people-search__submit { min-width: 76px; white-space: nowrap; font-weight: 600; }
.people-search p { margin: 10px 0 0; color: var(--text-color-secondary); font-size: 13px; }

.people-state {
    display: grid;
    justify-items: center;
    gap: 10px;
    padding: clamp(30px, 6vw, 64px) 8px;
    color: var(--text-color-secondary);
    text-align: center;
    font-size: 14px;
}
.people-state__icon {
    width: 48px;
    height: 48px;
    padding: 13px;
    border-radius: 14px;
    background: var(--chat-tint);
    color: var(--color-primary-active);
}
.people-state h2 { margin: 2px 0 0; color: var(--text-color-primary); font-size: 16px; }
.people-state p { margin: 0; }

.people-results { margin-top: 24px; }
.people-results h2 { margin: 0 0 10px; font-size: 14px; }
.people-results__list {
    margin: 0;
    padding: 0;
    list-style: none;
    border: 1px solid var(--chat-border);
    border-radius: var(--border-radius-large);
    background: var(--bg-color-white);
}
.people-results__list li + li { border-top: 1px solid var(--chat-border); }
.people-result {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    align-items: center;
    gap: 12px;
    padding: 13px clamp(12px, 2vw, 18px);
    border-radius: var(--border-radius-base);
    color: inherit;
    text-decoration: none;
}
.people-result:hover { background: var(--chat-tint); }
.people-result__text { min-width: 0; overflow-wrap: anywhere; }
.people-result strong { font-size: 15px; }
.people-result small { display: block; margin-top: 2px; color: var(--text-color-secondary); font-size: 12px; }
.people-result p { margin: 4px 0 0; color: var(--text-color-regular); font-size: 13px; }
.people-result__arrow { color: var(--text-color-secondary); }
.people-back:focus-visible, .people-result:focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.people-pager { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 12px; margin-top: 16px; font-size: 13px; }

@media (max-width: 820px) {
    .people-header h1 { font-size: 16px; }
    .people-search :deep(input) { font-size: 16px; }
}
</style>
