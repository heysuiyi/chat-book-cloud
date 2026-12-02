<template>
    <el-select :model-value="modelValue" class="article-tag-filter" aria-label="按标签筛选"
        placeholder="标签" filterable remote remote-show-suffix clearable
        :reserve-keyword="false" :remote-method="loadOptions" :loading="loading"
        placement="bottom-end" no-data-text="没有匹配的标签"
        @visible-change="handleVisibility" @update:model-value="$emit('update:modelValue', $event)">
        <el-option v-for="tag in options" :key="tag.name" :label="tag.name" :value="tag.name" />
    </el-select>
</template>

<script setup>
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
        if (version === requestVersion) options.value = Array.isArray(result) ? result : [];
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
    --el-fill-color-blank: var(--browse-inset);
}

.article-tag-filter :deep(.el-select__wrapper) {
    min-height: 36px;
    border-radius: 9px;
    box-shadow: none;
}

.article-tag-filter :deep(.el-select__wrapper.is-focused) {
    outline: 2px solid var(--color-primary);
    outline-offset: -2px;
}

@media (max-width: 820px) {
    .article-tag-filter { width: 124px; }
}
</style>
