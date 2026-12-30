<template>
    <div ref="root" class="model-control" @keydown.esc="handleEscape">
        <button ref="trigger" type="button" class="model-trigger" aria-haspopup="dialog"
            :aria-expanded="open" aria-label="思考强度与模型" @click="toggle">
            <span class="model-trigger-label" :title="modelName">{{ modelName }}</span>
            <span v-if="effortOptions.length" class="model-trigger-effort">{{ currentLabel }}</span>
        </button>

        <Teleport to="body">
            <section v-if="open" ref="popover" class="model-popover" :style="position"
                role="dialog" :aria-label="showingModels ? '选择模型' : '思考强度'" @keydown.esc="handleEscape">
                <template v-if="!showingModels">
                    <div class="effort-top">
                        <button v-if="effortOptions.length" type="button" class="effort-action"
                            :aria-label="quickLabel" :title="quickLabel" :aria-pressed="previewEffort === quickEffort"
                            @click="store.selectEffort(quickEffort)"><Zap :size="15" aria-hidden="true" /></button>
                        <div class="effort-title">
                            <span v-if="effortOptions.length" class="model-heading-effort" aria-live="polite">{{ currentLabel }}</span>
                            <p v-else class="model-status" role="status">{{ effortStatus }}</p>
                            <button ref="modelHeading" type="button" class="model-heading"
                                :aria-label="'切换模型，当前为 ' + modelName" @click="openModels">
                                <span class="model-trigger-label" :title="modelName">{{ modelName }}</span>
                                <ChevronRight :size="12" aria-hidden="true" />
                            </button>
                        </div>
                        <button v-if="effortOptions.length" type="button" class="effort-action"
                            :aria-label="resetLabel" :title="resetLabel" @click="store.selectEffort(store.defaultEffort)">
                            <RotateCcw :size="15" aria-hidden="true" />
                        </button>
                    </div>
                    <div v-if="effortOptions.length" class="effort-slider"
                        :class="{ 'is-dragging': dragProgress !== null }" :style="{ '--effort-progress': dragProgress ?? effortProgress }">
                        <div class="effort-track" aria-hidden="true">
                            <div class="effort-ticks">
                                <span v-for="(effort, index) in effortOptions" :key="effort" :class="{ past: index < previewIndex }"></span>
                            </div>
                        </div>
                        <input ref="slider" class="effort-input" type="range" min="0" :max="effortOptions.length - 1"
                            :value="previewIndex" aria-label="思考强度" :aria-valuetext="currentLabel"
                            :title="store.auto ? '按实际调用模型支持的档位调整，不支持时沿用默认设置' : undefined"
                            @input="store.selectEffort(effortOptions[$event.target.valueAsNumber])"
                            @pointerdown="startEffortDrag" @pointermove="moveEffortDrag" @pointerup="finishEffortDrag"
                            @pointercancel="cancelEffortDrag" @lostpointercapture="cancelEffortDrag" />
                    </div>
                </template>

                <template v-else>
                    <div class="model-menu-title">
                        <button ref="backButton" type="button" class="model-back" aria-label="返回思考强度" @click="backToEffort">
                            <ChevronLeft :size="16" aria-hidden="true" />
                        </button>
                        <span>选择模型</span>
                    </div>
                    <div class="model-list" role="group" aria-label="可选模型" @keydown="navigateModels">
                        <button v-if="store.canSelectAuto" type="button" class="model-item" :aria-pressed="store.auto" @click="chooseAuto">
                            <span>自动选择</span><Check v-if="store.auto" :size="15" aria-hidden="true" />
                        </button>
                        <button v-for="{ provider, model } in options" :key="provider.id + ':' + model.id" type="button" class="model-item"
                            :disabled="!provider.configured" :aria-pressed="isSelected(provider.id, model.id)" @click="choose(provider.id, model.id)">
                            <span>{{ displayModelName(model) }}</span>
                            <Check v-if="isSelected(provider.id, model.id)" :size="15" aria-hidden="true" />
                        </button>
                        <p v-if="store.loadingProviders || loadingCatalogs" class="model-status" role="status">正在读取模型目录…</p>
                        <p v-else-if="!options.length && !store.catalogError" class="model-status" role="status">暂无可选模型</p>
                    </div>
                    <p v-if="store.catalogError" class="model-status" role="status">{{ store.catalogError }}</p>
                </template>
            </section>
        </Teleport>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import Zap from '@lucide/vue/dist/esm/icons/zap.mjs';
import RotateCcw from '@lucide/vue/dist/esm/icons/rotate-ccw.mjs';
import ChevronLeft from '@lucide/vue/dist/esm/icons/chevron-left.mjs';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
const open = ref(false);
const showingModels = ref(false);
const root = ref(null);
const trigger = ref(null);
const modelHeading = ref(null);
const slider = ref(null);
const backButton = ref(null);
const popover = ref(null);
const position = ref({});
const modelName = computed(() => store.auto ? '自动选择' : displayModelName(store.activeModel));
const effortOptions = computed(() => store.supportedEfforts);
const effortIndex = computed(() => effortOptions.value.indexOf(store.activeEffort));
const effortProgress = computed(() => effortIndex.value / Math.max(1, effortOptions.value.length - 1));
const dragProgress = ref(null);
const previewIndex = computed(() => dragProgress.value == null ? effortIndex.value
    : Math.round(dragProgress.value * (effortOptions.value.length - 1)));
const previewEffort = computed(() => effortOptions.value[previewIndex.value]);
const effortLabels = { default: '默认', none: '关闭', low: '普通', medium: '中等', high: '高' };
const currentLabel = computed(() => effortLabels[previewEffort.value]);
const quickEffort = computed(() => effortOptions.value.includes('low') ? 'low' : effortOptions.value[0]);
const quickLabel = computed(() => '快速响应，切换到' + effortLabels[quickEffort.value] + '强度');
const resetLabel = computed(() => '重置为' + effortLabels[store.defaultEffort] + '强度');
let effortDrag = null;
const effortStatus = computed(() => {
    if (store.catalogError) return store.catalogError;
    if (store.loadingProviders || loadingCatalogs.value) return '正在读取模型设置…';
    return store.activeModel ? '当前模型不支持调整思考强度' : '请选择模型';
});
const loadingCatalogs = computed(() => Object.keys(store.loadingCatalogs).length > 0);
const options = computed(() => store.providers.flatMap(provider =>
    store.modelsFor(provider.id).map(model => ({ provider, model }))));

function displayModelName(model) {
    const label = model?.label || model?.id || '模型';
    const claude = /^claude-(sonnet|opus|haiku)-(\d+)-(\d+)$/.exec(label);
    if (!claude) return label;

    const [, family, major, minor] = claude;
    return `Claude ${family[0].toUpperCase()}${family.slice(1)} ${major}.${minor}`;
}

function startEffortDrag(event) {
    if (!event.isPrimary || event.button !== 0 || effortDrag) return;

    const input = event.currentTarget;
    const { left, width } = input.getBoundingClientRect();
    const thumbRadius = parseFloat(getComputedStyle(input).getPropertyValue('--effort-thumb-size')) / 2;
    const travel = width - thumbRadius * 2;
    if (!(travel > 0)) return;

    const start = left + thumbRadius;
    const offset = event.clientX - (start + effortProgress.value * travel);
    const onThumb = Math.abs(offset) <= thumbRadius;
    effortDrag = { pointerId: event.pointerId, start, travel, x: event.clientX, onThumb, grabOffset: onThumb ? offset : 0 };
    event.preventDefault();
    input.focus({ preventScroll: true });
    input.setPointerCapture(event.pointerId);
}

function progressAtPointer(clientX) {
    const { start, travel, grabOffset } = effortDrag;
    return Math.min(1, Math.max(0, (clientX - start - grabOffset) / travel));
}

function moveEffortDrag(event) {
    if (effortDrag?.pointerId !== event.pointerId) return;
    if (dragProgress.value == null && Math.abs(event.clientX - effortDrag.x) < 2) return;
    // Ease into each stop, keeping one-to-one pointer travel between stops.
    const max = effortOptions.value.length - 1;
    const position = progressAtPointer(event.clientX) * max;
    const stop = Math.round(position);
    const delta = position - stop;
    const step = effortDrag.travel / max;
    const distance = Math.abs(delta) * step / Math.min(20, step * .24);
    const t = Math.max(0, Math.min(1, (distance - .22) / .78));
    dragProgress.value = (stop + delta * t * t * (3 - 2 * t)) / max;
}

function finishEffortDrag(event) {
    if (effortDrag?.pointerId !== event.pointerId) return;

    const index = Math.round(progressAtPointer(event.clientX) * (effortOptions.value.length - 1));
    if (dragProgress.value != null || !effortDrag.onThumb) store.selectEffort(effortOptions.value[index]);
    resetEffortDrag();
}

function resetEffortDrag() {
    effortDrag = null;
    dragProgress.value = null;
}

function cancelEffortDrag(event) {
    if (effortDrag?.pointerId === event.pointerId) resetEffortDrag();
}

watch([open, showingModels, effortOptions], resetEffortDrag);

function positionPopover() {
    if (!open.value || !trigger.value) return;

    const anchor = trigger.value.getBoundingClientRect();
    const gap = 8;
    const margin = 12;
    const viewportWidth = document.documentElement.clientWidth;
    const viewportHeight = document.documentElement.clientHeight;
    const width = Math.min(256, viewportWidth - margin * 2);
    const left = Math.max(margin, Math.min(anchor.right - width, viewportWidth - width - margin));
    const above = anchor.top - margin - gap;
    const below = viewportHeight - anchor.bottom - margin - gap;
    const preferredHeight = showingModels.value ? 332 : 110;
    const placeAbove = above >= preferredHeight || above >= below;

    position.value = {
        left: `${left}px`,
        width: `${width}px`,
        maxHeight: `${Math.max(0, placeAbove ? above : below)}px`,
        top: placeAbove ? 'auto' : `${anchor.bottom + gap}px`,
        bottom: placeAbove ? `${viewportHeight - anchor.top + gap}px` : 'auto'
    };
}

function toggle() {
    open.value = !open.value;
    if (!open.value) return;

    showingModels.value = false;
    positionPopover();
    store.ensureProviders().then(() => {
        if (store.activeProvider) store.loadCatalog(store.activeProvider.id);
    });
    focusEffort();
}

function focusEffort() {
    nextTick(() => (slider.value ?? modelHeading.value)?.focus({ preventScroll: true }));
}

async function openModels() {
    showingModels.value = true;
    positionPopover();
    const request = store.loadSelectableCatalogs();
    await nextTick();
    const current = () => popover.value?.querySelector('.model-item[aria-pressed="true"]:enabled');
    (current() ?? backButton.value)?.focus();
    await request;
    await nextTick();
    if (showingModels.value && document.activeElement === backButton.value) current()?.focus();
}

function navigateModels(event) {
    if (!['ArrowUp', 'ArrowDown', 'Home', 'End'].includes(event.key)) return;
    const items = [...event.currentTarget.querySelectorAll('.model-item:enabled')];
    const index = items.indexOf(event.target);
    if (index < 0) return;
    event.preventDefault();
    const next = event.key === 'Home' ? 0 : event.key === 'End' ? items.length - 1
        : (index + items.length + (event.key === 'ArrowUp' ? -1 : 1)) % items.length;
    items[next].focus();
}

function backToEffort() {
    showingModels.value = false;
    positionPopover();
    focusEffort();
}

function handleEscape(event) {
    if (!open.value) return;

    event.preventDefault();
    event.stopPropagation();
    if (showingModels.value) {
        backToEffort();
        return;
    }
    open.value = false;
    nextTick(() => trigger.value?.focus());
}

function choose(providerId, modelId) {
    if (!isSelected(providerId, modelId)) store.select(providerId, modelId);
    backToEffort();
}

function chooseAuto() {
    store.selectAuto();
    backToEffort();
}

function isSelected(providerId, modelId) {
    return store.selection?.providerId === providerId && store.selection?.modelId === modelId;
}

function closeOutside(event) {
    if (open.value && !root.value?.contains(event.target) && !popover.value?.contains(event.target)) open.value = false;
}

onMounted(() => {
    document.addEventListener('pointerdown', closeOutside);
    document.addEventListener('focusin', closeOutside);
    window.addEventListener('resize', positionPopover);
    window.addEventListener('scroll', positionPopover, true);
});
onBeforeUnmount(() => {
    document.removeEventListener('pointerdown', closeOutside);
    document.removeEventListener('focusin', closeOutside);
    window.removeEventListener('resize', positionPopover);
    window.removeEventListener('scroll', positionPopover, true);
});
</script>

<style scoped>
.model-control { position: relative; min-width: 0; }
.model-trigger, .model-heading, .model-item, .model-back, .effort-action {
    display: flex; align-items: center; gap: .45rem; border: 0; background: transparent;
    color: inherit; cursor: pointer; font: inherit;
}
.model-trigger {
    max-width: min(55vw, 18rem); min-height: 30px; padding: 0 8px; gap: 4px;
    border-radius: var(--border-radius-round); font-size: 13px;
}
.model-trigger svg, .model-item svg { flex-shrink: 0; }
.model-trigger-label { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-trigger-effort { color: var(--text-color-secondary); white-space: nowrap; }
.model-trigger:hover, .model-trigger[aria-expanded="true"] {
    background: var(--bg-color-base);
}
.model-popover {
    /* Teleport mounts under body, so use the site theme inherited from html. */
    --picker-accent: var(--color-primary);
    --picker-muted: var(--text-color-secondary);
    --picker-hover: color-mix(in srgb, var(--picker-accent) 12%, var(--bg-color-white));
    --picker-track: color-mix(in srgb, var(--text-color-primary) 12%, var(--bg-color-white));
    position: fixed; z-index: var(--z-index-popover); box-sizing: border-box; padding: 6px 12px;
    overflow: auto; overscroll-behavior: contain;
    border: 1px solid var(--border-color-base); border-radius: 18px;
    background: var(--bg-color-white); box-shadow: var(--box-shadow-hover);
    color: var(--text-color-primary);
}
.effort-top { display: flex; align-items: start; margin-inline: -6px; }
.effort-title { flex: 1; min-width: 0; text-align: center; padding-top: 4px; }
.model-heading {
    margin-inline: auto; max-width: 100%; min-height: 24px; padding-inline: 8px; gap: 2px;
    border-radius: 6px; font-size: 12px; color: var(--text-color-regular);
}
.model-heading svg { flex: none; }
.effort-action {
    flex: none; width: 30px; min-height: 30px; padding: 0;
    justify-content: center; color: var(--picker-muted); border-radius: var(--border-radius-base);
}
.model-heading-effort { font-size: 14px; line-height: 20px; font-weight: 550; }
.model-status, .model-menu-title { color: var(--picker-muted); }
.model-popover button:enabled:not([aria-pressed="true"]):hover {
    background: color-mix(in srgb, var(--text-color-primary) 6%, var(--bg-color-white));
    color: var(--text-color-primary);
}
.model-popover button[aria-pressed="true"] {
    background: var(--picker-hover); color: var(--color-primary-active);
}
.effort-slider {
    --effort-thumb-size: 28px;
    --effort-thumb-radius: calc(var(--effort-thumb-size) / 2);
    --effort-thumb-center: calc(var(--effort-thumb-radius) + (100% - var(--effort-thumb-size)) * var(--effort-progress));
    --effort-motion: 220ms cubic-bezier(.22,.8,.25,1);
    position: relative; display: grid; align-items: center; margin-top: 4px;
}
.effort-slider.is-dragging { --effort-motion: 0ms; }
/* Keep native keyboard input while the visible thumb follows the pointer. */
.effort-slider::after {
    content: ''; position: absolute; z-index: 1; top: 50%; left: var(--effort-thumb-center);
    transform: translate(-50%, -50%); pointer-events: none;
    box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size);
    border: 1px solid var(--border-color-base); border-radius: 50%; background: var(--bg-color-white);
    box-shadow: var(--box-shadow-base);
    transition: left var(--effort-motion);
}
.effort-track {
    position: relative; grid-area: 1 / 1; height: 24px; overflow: hidden;
    border-radius: 999px; background: var(--picker-track); box-shadow: inset 0 0 0 1px var(--border-color-base);
    pointer-events: none;
}
.effort-track::before {
    content: ''; position: absolute; inset: 0 auto 0 0;
    width: var(--effort-thumb-center); background: var(--picker-accent);
    transition: width var(--effort-motion);
}
.effort-ticks {
    position: absolute; inset: 0 var(--effort-thumb-radius);
    display: flex; align-items: center; justify-content: space-between;
}
.effort-ticks span {
    width: 4px; height: 4px; margin-inline: -2px; border-radius: 50%;
    background: color-mix(in srgb, var(--picker-muted) 65%, transparent);
}
.effort-ticks .past { background: color-mix(in srgb, var(--on-accent-color) 65%, transparent); }
.effort-input {
    appearance: none; grid-area: 1 / 1; position: relative; width: 100%; min-width: 0; height: 34px;
    margin: 0; padding: 0; border: 0; border-radius: 999px; background: transparent; cursor: pointer; touch-action: pan-y;
}
.effort-slider.is-dragging .effort-input { cursor: grabbing; }
.effort-input::-webkit-slider-thumb {
    appearance: none; width: var(--effort-thumb-size); height: var(--effort-thumb-size); opacity: 0;
}
.effort-input::-moz-range-thumb {
    box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size); opacity: 0;
}
@media (prefers-reduced-motion: reduce) {
    .effort-slider { --effort-motion: 0ms; }
}
.model-menu-title { display: flex; align-items: center; gap: .35rem; font-size: 13px; }
.model-back { min-height: 28px; padding-inline: 5px; border-radius: 6px; }
.effort-input:focus-visible, .model-popover button:focus-visible, .model-trigger:focus-visible {
    outline: 2px solid var(--color-primary-active); outline-offset: -2px;
}
.model-list { max-height: min(36dvh, 16rem); overflow-y: auto; overscroll-behavior: contain; margin-top: 3px; }
.model-item {
    box-sizing: border-box; width: 100%; justify-content: space-between; min-height: 32px;
    padding: .35rem .55rem; border-radius: 7px; text-align: left; font-size: .83rem;
}
.model-item span { overflow-wrap: anywhere; }
.model-item:disabled { opacity: .55; cursor: default; }
.model-status { margin: .45rem .55rem .2rem; font-size: .75rem; }
@media (pointer: coarse) {
    .model-popover button, .effort-input { min-height: 44px; }
    .model-back, .effort-action { width: 44px; }
}
</style>
