<template>
    <span class="ui-image" :style="{ '--image-fit': fit }">
        <span v-if="!loaded && !failed && $slots.placeholder" class="ui-image__placeholder"><slot name="placeholder" /></span>
        <img v-if="src && !failed" :src="src" :alt="alt" :loading="lazy ? 'lazy' : undefined"
            @load="loaded = true" @error="failed = true" />
        <slot v-if="!src || failed" name="error" />
    </span>
</template>
<script setup>
import { ref, watch } from 'vue';
const props = defineProps({ src: String, alt: { type: String, default: '' }, fit: String, lazy: Boolean });
const loaded = ref(false);
const failed = ref(false);
watch(() => props.src, () => { loaded.value = false; failed.value = false; });
</script>
