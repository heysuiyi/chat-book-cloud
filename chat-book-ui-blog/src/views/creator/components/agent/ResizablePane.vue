<template>
    <aside ref="pane" :id="id" :aria-label="label" :style="{ '--pane-width': width }">
        <div v-if="!disabled" class="pane-splitter" :class="{ 'is-dragging': drag }"
            role="separator" aria-orientation="vertical" tabindex="0" :aria-controls="id"
            :aria-label="'调整' + label + '宽度'" title="左右拖动调整宽度，双击恢复默认"
            :aria-valuemin="minWidth" :aria-valuemax="Math.round(maximum)" :aria-valuenow="Math.round(actual)"
            :aria-valuetext="Math.round(actual) + ' 像素'"
            @pointerdown="start" @pointermove="move" @pointerup="finish"
            @pointercancel="finish" @lostpointercapture="finish"
            @keydown="adjust" @dblclick="preferred = null" />
        <slot />
    </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';

const props = defineProps({
    id: { type: String, required: true },
    label: { type: String, required: true },
    minWidth: { type: Number, required: true },
    maxWidth: { type: Function, required: true },
    proportional: Boolean,
    disabled: Boolean
});
const pane = ref(null);
const available = ref(0);
const actual = ref(0);
const preferred = ref(null);
const drag = ref(null);
const maximum = computed(() => Math.max(props.minWidth, props.maxWidth(available.value)));
const clamp = value => Math.min(maximum.value, Math.max(props.minWidth, value));
const width = computed(() => {
    // A nested outline must fall back to its own CSS default, not inherit the canvas width.
    if (preferred.value == null || props.disabled) return 'initial';
    return clamp(props.proportional ? preferred.value * available.value : preferred.value) + 'px';
});

function measure() {
    available.value = pane.value.parentElement.getBoundingClientRect().width;
    actual.value = pane.value.getBoundingClientRect().width;
    if (!actual.value || actual.value >= available.value) drag.value = null;
}
let observer;
onMounted(() => {
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    observer = new ResizeObserver(measure);
    observer.observe(pane.value.parentElement);
    observer.observe(pane.value);
});
watch(() => props.disabled, () => { drag.value = null; });
onBeforeUnmount(() => observer?.disconnect());

function resize(value) {
    const pixels = clamp(value);
    preferred.value = props.proportional ? pixels / available.value : pixels;
}

function start(event) {
    if (!event.isPrimary || event.button !== 0 || drag.value) return;
    measure();
    if (!actual.value || actual.value >= available.value) return;
    event.preventDefault();
    event.currentTarget.setPointerCapture(event.pointerId);
    drag.value = { pointerId: event.pointerId, x: event.clientX, width: actual.value };
}

function move(event) {
    if (!drag.value || drag.value.pointerId !== event.pointerId) return;
    resize(drag.value.width + drag.value.x - event.clientX);
}

function finish(event) {
    if (drag.value?.pointerId === event.pointerId) drag.value = null;
}

function adjust(event) {
    if (event.isComposing || drag.value || event.altKey || event.ctrlKey || event.metaKey) return;
    if (!['ArrowLeft', 'ArrowRight', 'Home', 'End', 'Enter'].includes(event.key)) return;
    measure();
    if (!actual.value || actual.value >= available.value) return;
    event.preventDefault();
    if (event.key === 'Enter') preferred.value = null;
    else if (event.key === 'Home') resize(props.minWidth);
    else if (event.key === 'End') resize(maximum.value);
    else resize(actual.value + (event.key === 'ArrowLeft' ? 10 : -10));
}
</script>

<style scoped>
.pane-splitter {
    position: absolute;
    inset-block: 0;
    inset-inline-start: -4px;
    width: 10px;
    z-index: 3;
    cursor: col-resize;
    touch-action: none;
    user-select: none;
}
.pane-splitter:is(:hover, :focus-visible, .is-dragging)::after {
    content: "";
    position: absolute;
    inset-block: 0;
    inset-inline-start: 2px;
    border-inline-start: 3px solid var(--color-primary);
}
.pane-splitter:hover:not(:focus-visible, .is-dragging)::after { opacity: .5; }
.pane-splitter:focus-visible { outline: none; }
@media (pointer: coarse) {
    .pane-splitter { width: 20px; inset-inline-start: -10px; }
    .pane-splitter::after { margin-inline-start: 6px; }
}
</style>
