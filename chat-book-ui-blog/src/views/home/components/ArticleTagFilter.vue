<template>
    <UiSelect :model-value="modelValue" :options="options" class="article-tag-filter" aria-label="按标签筛选"
        placeholder="标签" searchable clearable :loading="loading" no-data-text="没有匹配的标签"
        @search="loadOptions" @visible-change="handleVisibility" @update:model-value="$emit('update:modelValue', $event)" />
</template>

<script setup>
import UiSelect from '@/components/ui/UiSelect.vue';
import { ref } from 'vue';
import { getHotAuthorTags, searchAuthorTags } from '@/views/article/_domain/tag.js';

defineProps({ modelValue: { type: String, default: '' } });
defineEmits(['update:modelValue']);

const options = ref([]);
const loading = ref(false);
let requestVersion = 0;

async function loadOptions(query = '') {
    const version = ++requestVersion;
    const keyword = query.trim();
    loading.value = true;
    try {
        const result = keyword ? await searchAuthorTags(keyword, 20) : await getHotAuthorTags(20);
        if (version === requestVersion) options.value = Array.isArray(result) ? result.map(tag => ({ value: tag.name, label: tag.name })) : [];
    } catch {
        if (version === requestVersion) options.value = [];
    } finally {
        if (version === requestVersion) loading.value = false;
    }
}

function handleVisibility(visible) {
    if (visible) {
        loadOptions();
    } else {
        requestVersion++;
        loading.value = false;
    }
}
</script>

<style scoped>
.article-tag-filter {
    width: 150px;
    flex-shrink: 0;
    margin-left: auto;
    --control-bg: var(--browse-inset);
}

.article-tag-filter :deep(.ui-select__wrapper) {
    min-height: 36px;
    border-radius: 9px;
    box-shadow: none;
}

.article-tag-filter :deep(.ui-select__wrapper.is-focused) {
    outline: 2px solid var(--color-primary);
    outline-offset: -2px;
}

@media (max-width: 820px) {
    .article-tag-filter { width: 124px; }
}
</style>
