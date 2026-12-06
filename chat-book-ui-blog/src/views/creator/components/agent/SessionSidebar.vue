<template>
    <div class="session-sidebar">
        <div class="sidebar-actions">
            <UiButton class="new-session-btn" text @click="handleNewSession">
                <UiIcon aria-hidden="true"><PenLine /></UiIcon>
                <span>新对话</span>
            </UiButton>

            <UiInput
                v-model="searchKeyword"
                class="search-input"
                size="small"
                clearable
                aria-label="搜索会话标题"
                placeholder="搜索会话标题"
                @input="handleSearchInput"
                @clear="handleSearchClear"
            >
                <template #prefix>
                    <UiIcon aria-hidden="true"><Search /></UiIcon>
                </template>
            </UiInput>
        </div>

        <section class="history-section" aria-labelledby="agent-session-list-title">
            <h3 id="agent-session-list-title" class="session-list-title">会话列表</h3>
            <ul v-if="visibleSessions.length" class="session-list">
                <li
                    v-for="item in visibleSessions"
                    :key="item.id"
                    class="session-row"
                    :class="{ 'is-active': item.id === store.sessionId }"
                >
                    <button
                        type="button"
                        class="session-item"
                        :aria-current="item.id === store.sessionId ? 'true' : undefined"
                        @click="handleSelectSession(item.id)"
                    >
                        <UiIcon class="session-icon" aria-hidden="true"><ChatDotRound /></UiIcon>
                        <span class="session-name" :title="item.title">{{ item.title }}</span>
                        <span v-if="item.id !== store.sessionId && store.isSessionRunning(item.id)"
                            class="ui-spinner session-spinner" role="img" aria-label="任务进行中"></span>
                    </button>
                    <button
                        type="button"
                        class="delete-session-btn"
                        :aria-label="`删除会话 ${item.title}`"
                        title="删除会话"
                        :disabled="store.loadingSession || Boolean(store.deletingSessionId) || store.isSessionRunning(item.id)"
                        @click="handleDeleteSession(item)"
                    >
                        <UiIcon aria-hidden="true"><Trash /></UiIcon>
                    </button>
                </li>
            </ul>

            <div v-if="store.sessionHistoryLoading" class="session-skeleton-list">
                <div v-for="index in 5" :key="index" class="session-skeleton">
                    <span class="session-skeleton__title"></span>
                </div>
            </div>

            <div v-else-if="!visibleSessions.length" class="empty-hint">
                {{ searchKeyword.trim() ? '没有匹配的会话。' : '还没有会话，先开始一段新对话。' }}
            </div>

            <UiButton
                v-if="store.hasMoreSessionHistory && !store.sessionHistoryLoading"
                class="load-more-btn"
                text
                :loading="store.sessionHistoryLoadingMore"
                @click="store.loadMoreSessionHistory"
            >
                加载更多
            </UiButton>
        </section>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { computed, inject, onBeforeUnmount, ref, watch } from 'vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { confirmAction } from '@/utils/feedback.js';
import { MessageCircleMore as ChatDotRound, PenLine, Search, Trash } from '@/components/ui/icons.js';

const store = useAgentStudioStore();
const mobilePanel = inject('workspaceMobilePanel');
const searchKeyword = ref('');
let searchTimer = null;

const visibleSessions = computed(() => store.sessionHistoryLoading ? [] : store.sessionHistory);

watch(() => store.sessionHistoryKeyword, (nextKeyword) => {
    searchKeyword.value = nextKeyword ?? '';
}, { immediate: true });

const handleSearch = async () => {
    await store.refreshSessionHistory(searchKeyword.value);
};

const handleSearchInput = () => {
    window.clearTimeout(searchTimer);
    searchTimer = window.setTimeout(() => {
        handleSearch();
    }, 260);
};

const handleSearchClear = async () => {
    window.clearTimeout(searchTimer);
    await handleSearch();
};

const handleNewSession = async () => {
    mobilePanel?.close();
    await store.openFreshSession();
};

const handleSelectSession = async (targetSessionId) => {
    mobilePanel?.close();
    await store.openSessionHistory(targetSessionId);
};

const handleDeleteSession = async (item) => {
    try {
        await confirmAction(`确定删除「${item.title}」吗？`, '删除会话', {
            confirmButtonText: '删除',
            cancelButtonText: '取消',
            type: 'warning'
        });
        await store.removeSession(item.id);
    } catch (error) {
        if (error === 'cancel' || error === 'close') return;
        console.error('Failed to delete agent session:', error);
    }
};

onBeforeUnmount(() => {
    window.clearTimeout(searchTimer);
});
</script>

<style scoped>
.session-sidebar {
    display: flex;
    flex-direction: column;
}

.sidebar-actions {
    display: grid;
    gap: 6px;
    padding-bottom: 12px;
    border-bottom: 1px solid var(--border-color-base);
}

.new-session-btn {
    --control-hover-bg: var(--workspace-hover);
    --control-hover-border: transparent;
    justify-content: flex-start;
    gap: 8px;
    min-height: 36px;
    padding-inline: 8px;
    border-radius: 8px;
    font-size: 13px;
    font-weight: 600;
}

.new-session-btn .ui-icon {
    color: var(--color-primary-active);
    font-size: 15px;
}

.search-input :deep(.ui-input__wrapper) {
    --control-bg: var(--workspace-hover);
    border-radius: 8px;
    padding-inline: 8px;
}

.history-section {
    display: flex;
    flex-direction: column;
    gap: 2px;
    margin-top: 12px;
}

.session-list-title {
    margin: 0 8px 4px;
    color: var(--text-color-secondary);
    font-size: 12px;
    font-weight: 650;
}

.session-list,
.session-skeleton-list {
    display: grid;
    gap: 2px;
    margin: 0;
    padding: 0;
    list-style: none;
}

.session-row {
    display: flex;
    align-items: center;
    min-width: 0;
    padding-inline-end: 3px;
    border-radius: 8px;
}

.session-row:is(:hover, :focus-within) {
    background: var(--workspace-hover);
}

.session-row.is-active {
    background: var(--workspace-selection);
}

.session-item,
.delete-session-btn {
    display: inline-flex;
    align-items: center;
    border: 0;
    border-radius: 7px;
    background: transparent;
    color: var(--text-color-secondary);
    cursor: pointer;
}

.session-item {
    flex: 1;
    gap: 8px;
    min-width: 0;
    min-height: 36px;
    padding: 0 8px;
    text-align: start;
}

.session-row.is-active .session-item {
    color: var(--color-primary-active);
}

.session-item:focus-visible,
.delete-session-btn:focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: -2px;
}

.session-icon {
    flex: none;
    font-size: 15px;
}

.session-name {
    overflow: hidden;
    font-size: 13px;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.session-row.is-active .session-name {
    font-weight: 650;
}

.session-spinner {
    flex: none;
    margin-inline-start: auto;
    font-size: 12px;
    color: var(--text-color-secondary);
}

.delete-session-btn {
    flex: 0 0 28px;
    height: 28px;
    justify-content: center;
    padding: 0;
    opacity: 0;
    pointer-events: none;
    font-size: 15px;
    transition: background-color 0.15s ease, color 0.15s ease;
}

.session-row:is(:hover, :focus-within) .delete-session-btn {
    opacity: 1;
    pointer-events: auto;
}

.delete-session-btn:hover:not(:disabled) {
    background: color-mix(in srgb, var(--color-danger) 12%, transparent);
    color: var(--color-danger);
}

.session-row:is(:hover, :focus-within) .delete-session-btn:disabled {
    opacity: 0.4;
    cursor: not-allowed;
}

@media (hover: none) {
    .delete-session-btn {
        flex-basis: 36px;
        height: 36px;
        opacity: 1;
        pointer-events: auto;
    }

    .delete-session-btn:disabled {
        opacity: 0.4;
    }
}

.session-skeleton {
    display: flex;
    min-height: 36px;
    align-items: center;
    padding: 0 8px;
}

.session-skeleton__title {
    width: 72%;
    height: 12px;
    border-radius: 999px;
    background: linear-gradient(90deg, var(--border-color-light), var(--bg-color-hover), var(--border-color-light));
    background-size: 200% 100%;
}

@media (prefers-reduced-motion: no-preference) {
    .session-skeleton__title {
        animation: skeleton-shimmer 1.3s linear infinite;
    }
}

.empty-hint {
    padding: 20px 8px;
    text-align: center;
    font-size: 12px;
    line-height: 1.6;
    color: var(--text-color-secondary);
    background: var(--bg-color-glass);
    border-radius: 16px;
    border: 1px dashed var(--border-color-base);
}

.load-more-btn {
    margin-top: 12px;
    align-self: center;
    color: var(--text-color-regular);
}

.load-more-btn:hover {
    color: var(--color-primary);
}

@keyframes skeleton-shimmer {
    from {
        background-position: 200% 0;
    }

    to {
        background-position: -200% 0;
    }
}
</style>
