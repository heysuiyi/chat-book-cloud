<template>
    <div ref="root" class="model-control" @keydown.esc="handleEscape">
        <button ref="trigger" type="button" class="model-trigger" aria-haspopup="dialog"
            :aria-expanded="open" aria-label="模型与思考强度" @click="toggle">
            <span class="model-trigger-label">{{ modelName }}</span>
            <span v-if="store.supportedEfforts.length" class="model-trigger-effort">{{ effortLabel(store.activeEffort) }}</span>
            <ChevronDown :size="13" aria-hidden="true" />
        </button>

        <Teleport to="body">
            <section v-if="open" ref="popover" class="model-popover" :style="position"
                role="dialog" :aria-label="showingModels ? '选择模型' : '思考强度'" @keydown.esc="handleEscape">
                <template v-if="!showingModels">
                    <button ref="modelHeading" type="button" class="model-heading" @click="openModels">
                        <span class="model-heading-selection">
                            <span class="model-trigger-label">{{ modelName }}</span>
                            <span v-if="store.supportedEfforts.length" class="model-heading-effort">
                                {{ effortLabel(store.activeEffort) }}
                            </span>
                            <ChevronRight :size="12" class="model-heading-arrow" aria-hidden="true" />
                        </span>
                    </button>
                    <div v-if="store.supportedEfforts.length" class="effort-slider"
                        :class="{ 'is-dragging': dragProgress !== null }" :style="{ '--effort-progress': dragProgress ?? effortProgress }">
                        <div class="effort-track" aria-hidden="true">
                            <div class="effort-ticks">
                                <span v-for="effort in effortOptions" :key="effort"></span>
                            </div>
                        </div>
                        <input class="effort-input" type="range" min="0" :max="effortOptions.length - 1"
                            :value="effortIndex" aria-label="思考强度" :aria-valuetext="effortLabel(store.activeEffort)"
                            :title="store.activeEffort === 'none' && !store.supportedEfforts.includes('none') ? '此模型由厂商决定是否启用思考' : undefined"
                            @input="store.selectEffort(effortOptions[$event.target.valueAsNumber])"
                            @pointerdown="startEffortDrag" @pointermove="moveEffortDrag" @pointerup="finishEffortDrag"
                            @pointercancel="cancelEffortDrag" @lostpointercapture="cancelEffortDrag" />
                    </div>
                    <p v-else class="model-status" role="status">{{ effortStatus }}</p>
                </template>

                <template v-else>
                    <div class="model-menu-title">
                        <button ref="backButton" type="button" class="model-back" aria-label="返回思考强度" @click="backToEffort">
                            <ChevronLeft :size="16" aria-hidden="true" />
                        </button>
                        <span>选择模型</span>
                    </div>
                    <div class="model-list" aria-label="可选模型">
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
import ChevronDown from '@lucide/vue/dist/esm/icons/chevron-down.mjs';
import ChevronLeft from '@lucide/vue/dist/esm/icons/chevron-left.mjs';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
const open = ref(false);
const showingModels = ref(false);
const root = ref(null);
const trigger = ref(null);
const modelHeading = ref(null);
const backButton = ref(null);
const popover = ref(null);
const position = ref({});
const modelName = computed(() => store.auto ? '自动选择' : displayModelName(store.activeModel));
const effortOptions = computed(() => ['none', ...store.supportedEfforts.filter(level => level !== 'none')]);
const effortIndex = computed(() => effortOptions.value.indexOf(store.activeEffort));
const effortProgress = computed(() => effortIndex.value / Math.max(1, effortOptions.value.length - 1));
const dragProgress = ref(null);
let effortDrag = null;
const effortStatus = computed(() => {
    if (store.catalogError) return store.catalogError;
    if (store.loadingProviders || loadingCatalogs.value) return '正在读取模型设置…';
    if (store.auto) return '根据任务和厂商可用名额选择模型';
    return store.activeModel ? '此模型未提供思考强度档位' : '请选择模型';
});
const loadingCatalogs = computed(() => Object.keys(store.loadingCatalogs).length > 0);
const options = computed(() => store.providers.flatMap(provider =>
    store.modelsFor(provider.id).map(model => ({ provider, model }))));
const effortLabels = { none: '关闭', low: '低', medium: '中', high: '高' };

function displayModelName(model) {
    const label = model?.label || model?.id || '模型';
    const claude = /^claude-(sonnet|opus|haiku)-(\d+)-(\d+)$/.exec(label);
    if (!claude) return label;

    const [, family, major, minor] = claude;
    return `Claude ${family[0].toUpperCase()}${family.slice(1)} ${major}.${minor}`;
}

function effortLabel(value) {
    return effortLabels[value];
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
    effortDrag = { pointerId: event.pointerId, start, travel, grabOffset: Math.abs(offset) <= thumbRadius ? offset : 0 };
    event.preventDefault();
    input.focus({ preventScroll: true });
    input.setPointerCapture(event.pointerId);
}

function progressAtPointer(clientX) {
    const { start, travel, grabOffset } = effortDrag;
    return Math.min(1, Math.max(0, (clientX - start - grabOffset) / travel));
}

function moveEffortDrag(event) {
    if (effortDrag?.pointerId === event.pointerId) dragProgress.value = progressAtPointer(event.clientX);
}

function finishEffortDrag(event) {
    if (effortDrag?.pointerId !== event.pointerId) return;

    const index = Math.round(progressAtPointer(event.clientX) * (effortOptions.value.length - 1));
    store.selectEffort(effortOptions.value[index]);
    resetEffortDrag();
}

function resetEffortDrag() {
    effortDrag = null;
    dragProgress.value = null;
}

function cancelEffortDrag(event) {
    if (effortDrag?.pointerId === event.pointerId) resetEffortDrag();
}

watch(open, value => {
    if (!value) resetEffortDrag();
});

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
    const preferredHeight = showingModels.value ? 332 : 96;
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
    nextTick(() => modelHeading.value?.focus());
}

function openModels() {
    showingModels.value = true;
    positionPopover();
    store.loadSelectableCatalogs();
    nextTick(() => backButton.value?.focus());
}

function backToEffort() {
    showingModels.value = false;
    positionPopover();
    nextTick(() => modelHeading.value?.focus());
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
    window.addEventListener('resize', positionPopover);
    window.addEventListener('scroll', positionPopover, true);
});
onBeforeUnmount(() => {
    document.removeEventListener('pointerdown', closeOutside);
    window.removeEventListener('resize', positionPopover);
    window.removeEventListener('scroll', positionPopover, true);
});
</script>

<style scoped>
.model-control { position: relative; min-width: 0; }
.model-trigger, .model-heading, .model-item, .model-back {
    display: flex; align-items: center; gap: .45rem; border: 0; background: transparent;
    color: inherit; cursor: pointer; font: inherit;
}
.model-trigger {
    max-width: min(55vw, 18rem); min-height: 34px; padding: 0 .55rem;
    border-radius: 999px; font-size: var(--chat-ui-font-size, .84rem);
}
.model-trigger svg, .model-item svg { flex-shrink: 0; }
.model-trigger-label { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-trigger-effort { color: var(--text-color-secondary, #65717a); }
.model-trigger-effort { font-size: .75rem; white-space: nowrap; }
.model-trigger:hover, .model-trigger[aria-expanded="true"] {
    background: var(--bg-color-hover, #edf5f4);
}
.model-popover {
    /* Teleport mounts under body, so use the site theme inherited from html. */
    --picker-accent: var(--color-primary);
    --picker-muted: var(--text-color-secondary);
    --picker-hover: color-mix(in srgb, var(--picker-accent) 12%, var(--bg-color-white));
    --picker-track: color-mix(in srgb, var(--text-color-primary) 12%, var(--bg-color-white));
    position: fixed; z-index: 100; box-sizing: border-box; padding: 10px 12px 8px;
    overflow: auto; overscroll-behavior: contain;
    border: 1px solid var(--border-color-base); border-radius: 18px;
    background: var(--app-dropdown-bg); box-shadow: var(--box-shadow-hover);
    color: var(--text-color-primary);
}
.model-heading {
    width: 100%; min-height: 26px; padding: 0;
    border-radius: 6px; font-size: 14px; font-weight: 600;
}
.model-heading-selection {
    display: flex; flex: 1; min-width: 0; align-items: center; justify-content: center; gap: 4px;
}
.model-heading-effort, .model-heading-arrow, .model-status { color: var(--picker-muted); }
.model-heading svg, .model-heading-effort { flex-shrink: 0; }
.model-heading:hover, .model-back:hover, .model-item:hover, .model-item[aria-pressed="true"] { background: var(--picker-hover); }
.effort-slider {
    --effort-thumb-size: 30px;
    --effort-thumb-radius: calc(var(--effort-thumb-size) / 2);
    --effort-thumb-center: calc(var(--effort-thumb-radius) + (100% - var(--effort-thumb-size)) * var(--effort-progress));
    --effort-motion: 260ms ease-in-out;
    position: relative; display: grid; align-items: center; margin-top: 6px;
}
.effort-slider.is-dragging { --effort-motion: 0ms; }
/* Keep native keyboard input while the visible thumb follows the pointer. */
.effort-slider::after {
    content: ''; position: absolute; z-index: 1; top: 50%; left: var(--effort-thumb-center);
    transform: translate(-50%, -50%); pointer-events: none;
    box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size);
    border: 1px solid var(--picker-accent); border-radius: 50%; background: var(--bg-color-white);
    box-shadow: 0 0 0 1px color-mix(in srgb, var(--picker-accent) 35%, transparent);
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
.model-menu-title { display: flex; align-items: center; gap: .35rem; font-size: .84rem; font-weight: 600; }
.model-back { min-height: 28px; padding-inline: 5px; border-radius: 6px; }
.effort-input:focus-visible, .model-heading:focus-visible,
.model-back:focus-visible, .model-item:focus-visible {
    outline: 2px solid var(--color-primary-active); outline-offset: 2px;
}
.model-trigger:focus-visible { outline: 2px solid var(--color-primary-active, #147e79); outline-offset: 2px; }
.model-list { max-height: min(32dvh, 16rem); overflow-y: auto; overscroll-behavior: contain; margin-top: .5rem; }
.model-item {
    box-sizing: border-box; width: 100%; justify-content: space-between; min-height: 36px;
    padding: .35rem .55rem; border-radius: 7px; text-align: left; font-size: .83rem;
}
.model-item span { overflow-wrap: anywhere; }
.model-item:disabled { opacity: .55; cursor: default; }
.model-status { margin: .45rem .55rem .2rem; font-size: .75rem; }
</style>
