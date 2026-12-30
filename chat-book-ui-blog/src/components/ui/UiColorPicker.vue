<template>
    <UiDropdown>
        <button type="button" class="toolbar-btn" :aria-label="label" :title="label" @click="focusColorInput">
            <slot />
            <span class="color-swatch" :class="{ 'has-icon': $slots.default }" :style="{ backgroundColor: model || hex }" aria-hidden="true"></span>
        </button>
        <template #dropdown>
            <div class="color-panel">
                <label class="color-option">
                    {{ label }}
                    <input ref="colorInput" type="color" :value="hex" @change="setColor($event.target.value, opacity)" />
                </label>
                <label v-if="showAlpha" class="color-option">
                    不透明度
                    <input type="range" min="0" max="100" :value="opacity" @keydown.up.stop @keydown.down.stop
                        @change="setColor(hex, Number($event.target.value))" />
                </label>
                <UiDropdownItem @click="setColor(null, 100)">清除{{ label }}</UiDropdownItem>
            </div>
        </template>
    </UiDropdown>
</template>
<script setup>
import { computed, nextTick, ref } from 'vue';
import UiDropdown from './UiDropdown.vue';
import UiDropdownItem from './UiDropdownItem.vue';

defineProps({ label: { type: String, required: true }, showAlpha: Boolean });
const model = defineModel({ type: String, default: '#000000' });
const emit = defineEmits(['change']);
const colorInput = ref(null);
const hex = computed(() => model.value?.slice(0, 7) || '#000000');
const opacity = computed(() => model.value?.length === 9 ? Math.round(parseInt(model.value.slice(7), 16) / 255 * 100) : 100);

async function focusColorInput() {
    await nextTick();
    await nextTick();
    colorInput.value?.focus({ preventScroll: true });
}

function setColor(color, alpha) {
    const value = color && alpha < 100 ? color + Math.round(alpha / 100 * 255).toString(16).padStart(2, '0') : color;
    model.value = value;
    emit('change', value);
}
</script>
<style scoped>
.toolbar-btn { position: relative; }
.color-swatch.has-icon {
    position: absolute;
    inset-block-end: 3px;
    width: 16px;
    height: 4px;
    border-radius: 2px;
}
.color-swatch {
    width: 16px;
    height: 16px;
    border: 1px solid var(--border-color-base);
    border-radius: 4px;
}

.color-panel {
    display: grid;
    gap: 8px;
    padding: 8px;
}

.color-option {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    white-space: nowrap;
}

.color-option input[type='range'] {
    width: 90px;
    accent-color: var(--color-primary);
}
</style>
