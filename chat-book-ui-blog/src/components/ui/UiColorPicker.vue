<template>
    <span class="ui-color-picker">
        <input type="color" class="ui-color-picker__trigger" :aria-label="label" :value="hex"
            @change="setColor($event.target.value, opacity)" />
        <input v-if="showAlpha" type="range" min="0" max="100" :value="opacity"
            :aria-label="`${label}透明度`" @change="setColor(hex, Number($event.target.value))" />
        <button type="button" class="ui-close" :aria-label="`清除${label}`" @click="setColor(null, 100)">×</button>
    </span>
</template>
<script setup>
import { computed } from 'vue';

defineProps({ label: { type: String, required: true }, showAlpha: Boolean });
const model = defineModel({ type: String, default: '#000000' });
const emit = defineEmits(['change']);
const hex = computed(() => model.value?.slice(0, 7) || '#000000');
const opacity = computed(() => model.value?.length === 9 ? Math.round(parseInt(model.value.slice(7), 16) / 255 * 100) : 100);

function setColor(color, alpha) {
    const value = color && alpha < 100 ? color + Math.round(alpha / 100 * 255).toString(16).padStart(2, '0') : color;
    model.value = value;
    emit('change', value);
}
</script>
