<template>
    <form class="article-search c-search-shell" role="search" @submit.prevent="$emit('search')">
        <UiIcon aria-hidden="true"><Search /></UiIcon>
        <input v-model="keyword" class="c-search-shell__input" type="search" maxlength="100"
            aria-label="搜索文章" :placeholder="placeholder" />
        <button class="c-search-shell__button" type="submit">搜索</button>
    </form>
</template>

<script setup>
import { UiIcon } from '@/components/ui/primitives.js';
import { Search } from '@/components/ui/icons.js';

defineProps({ placeholder: { type: String, default: '搜索文章' } });
defineEmits(['search']);
const keyword = defineModel({ type: String, required: true });
</script>

<style scoped>
.article-search {
    --search-shell-height: 48px;
    --search-shell-radius: 12px;
    --search-shell-border: transparent;
    --search-shell-hover-border: transparent;
    --search-shell-focus-border: transparent;
    --search-shell-bg: color-mix(in srgb, var(--text-color-primary) 6%, var(--workspace-content-surface, var(--bg-color-base)));
    --search-shell-focus-bg: var(--bg-color-white);
    --search-shell-input-padding: 0 10px;
    --search-shell-button-width: 64px;
    --search-shell-button-color: var(--text-color-regular);
    width: min(100%, 640px);
    margin-inline: auto;
    padding: 4px 4px 4px 15px;
}

.article-search > .ui-icon {
    flex-shrink: 0;
    color: var(--text-color-secondary);
    font-size: 19px;
}

.article-search input {
    min-width: 0;
    align-self: stretch;
}

.article-search input::placeholder {
    color: var(--text-color-secondary);
}

.article-search button {
    flex-shrink: 0;
    border-radius: 8px;
}

.article-search button:focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: -2px;
}
</style>
