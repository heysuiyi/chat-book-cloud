<template>
    <nav v-if="pageCount > 1" class="ui-pagination" :aria-label="label">
        <p class="ui-pagination__summary" role="status" :aria-busy="disabled">
            第 {{ currentPage }} / {{ pageCount }} 页，共 {{ total }} 条
        </p>
        <div class="ui-pagination__actions">
            <button type="button" class="ui-button" :disabled="disabled || currentPage <= 1"
                @click="go(currentPage - 1)">上一页</button>
            <template v-for="(page, index) in pages" :key="page ?? `gap-${index}`">
                <span v-if="page === null" aria-hidden="true">…</span>
                <button v-else type="button" class="ui-button" :class="{ 'is-primary': page === currentPage }" :disabled="disabled"
                    :aria-label="`第 ${page} 页`" :aria-current="page === currentPage ? 'page' : undefined"
                    @click="go(page)">{{ page }}</button>
            </template>
            <button type="button" class="ui-button" :disabled="disabled || currentPage >= pageCount"
                @click="go(currentPage + 1)">下一页</button>
        </div>
    </nav>
</template>
<script setup>
import { computed } from 'vue';

const props = defineProps({
    label: { type: String, default: '分页' },
    disabled: Boolean,
    total: Number,
    pageSize: { type: Number, default: 10 },
    currentPage: { type: Number, default: 1 }
});
const emit = defineEmits(['update:currentPage', 'current-change']);
const pageCount = computed(() => Math.max(1, Math.ceil((props.total || 0) / props.pageSize)));
const pages = computed(() => {
    const start = Math.max(1, Math.min(props.currentPage - 2, pageCount.value - 4));
    const end = Math.min(pageCount.value, start + 4);
    const window = Array.from({ length: end - start + 1 }, (_, index) => start + index);
    return [...(start > 2 ? [1, null] : start === 2 ? [1] : []), ...window,
        ...(end < pageCount.value - 1 ? [null, pageCount.value] : end < pageCount.value ? [pageCount.value] : [])];
});

function go(page) {
    if (props.disabled || page === props.currentPage || page < 1 || page > pageCount.value) return;
    emit('update:currentPage', page);
    emit('current-change', page);
}
</script>
