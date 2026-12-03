<template>
    <span class="ui-avatar" :class="{ 'ui-avatar--square': shape === 'square' }" :style="{ '--avatar-size': diameter }">
        <img v-if="src && failedSource !== src" :src="src" :alt="alt" @error="failedSource = src" />
        <slot v-else><UserRound aria-hidden="true" /></slot>
    </span>
</template>

<script setup>
import { computed, ref } from 'vue';
import { UserRound } from '@/components/ui/icons.js';

const props = defineProps({
    src: String,
    alt: { type: String, default: '' },
    size: [Number, String],
    shape: String,
});
const failedSource = ref(null);
const diameter = computed(() => typeof props.size === 'number' ? `${props.size}px` : props.size === 'small' ? '24px' : '40px');
</script>
