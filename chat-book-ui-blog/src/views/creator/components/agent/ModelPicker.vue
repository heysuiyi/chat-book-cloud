<template>
    <div ref="root" class="model-control" @keydown.esc="handleEscape">
        <button ref="trigger" type="button" class="model-trigger" aria-haspopup="dialog"
            :aria-expanded="open" aria-label="模型与思考强度" @click="toggle">
            <Zap :size="14" aria-hidden="true" />
            <span class="model-trigger-label">{{ modelName }}</span>
            <span v-if="store.supportedEfforts.length" class="model-trigger-effort">{{ effortLabel(store.activeEffort) }}</span>
            <ChevronDown :size="13" aria-hidden="true" />
        </button>

        <Teleport to="body">
            <section v-if="open" ref="popover" class="model-popover" :style="position"
                role="dialog" :aria-label="showingModels ? '选择模型' : '思考强度'" @keydown.esc="handleEscape">
                <template v-if="!showingModels">
                    <button ref="modelHeading" type="button" class="model-heading" @click="openModels">
                        <Zap :size="14" class="model-heading-icon" aria-hidden="true" />
                        <span class="model-heading-selection">
                            <span class="model-trigger-label">{{ modelName }}</span>
                            <span v-if="store.supportedEfforts.length" class="model-heading-effort">
                                {{ effortLabel(store.activeEffort) }}
                            </span>
                            <ChevronRight :size="12" class="model-heading-arrow" aria-hidden="true" />
                        </span>
                    </button>
                    <div v-if="store.supportedEfforts.length" class="effort-slider" :style="{ '--effort-progress': effortProgress }">
                        <div class="effort-track" aria-hidden="true">
                            <div class="effort-ticks">
                                <span v-for="effort in effortOptions" :key="effort"></span>
                            </div>
                        </div>
                        <input class="effort-input" type="range" min="0" :max="effortOptions.length - 1"
                            :value="effortIndex" aria-label="思考强度" :aria-valuetext="effortLabel(store.activeEffort)"
                            @input="store.selectEffort(effortOptions[$event.target.valueAsNumber])" />
                    </div>
                    <p v-else class="model-status" role="status">{{ effortStatus }}</p>
                </template>

                <template v-else>
                    <div class="model-menu-title">
                        <button type="button" class="model-back" aria-label="返回思考强度" @click="backToEffort">
                            <ChevronLeft :size="16" aria-hidden="true" />
                        </button>
                        <span>选择模型</span>
                    </div>
                    <label class="model-search">
                        <Search :size="16" aria-hidden="true" />
                        <input ref="search" v-model="query" type="search" placeholder="搜索模型或厂商" aria-label="搜索模型或厂商" />
                    </label>

                    <div class="model-list" aria-label="可选模型">
                        <button v-if="showAuto" type="button" class="model-item" :aria-pressed="store.auto" @click="chooseAuto">
                            <span>自动选择</span><Check v-if="store.auto" :size="15" aria-hidden="true" />
                        </button>
                        <button v-if="showDefault" type="button" class="model-item" :aria-pressed="!store.selection && !store.auto" @click="choose()">
                            <span>服务端默认</span><Check v-if="!store.selection && !store.auto" :size="15" aria-hidden="true" />
                        </button>
                        <div v-for="{ provider, models } in groups" :key="provider.id" class="model-group">
                            <p class="provider-label">{{ provider.label }}<span v-if="!provider.configured"> · 未配置密钥</span></p>
                            <button v-for="model in models" :key="model.id" type="button" class="model-item"
                                :disabled="!provider.configured" :aria-pressed="isSelected(provider.id, model.id)" @click="choose(provider.id, model.id)">
                                <span>{{ displayModelName(model) }}</span>
                                <Check v-if="isSelected(provider.id, model.id)" :size="15" aria-hidden="true" />
                            </button>
                            <p v-if="store.loadingCatalogs[provider.id]" class="model-status" role="status">正在读取模型目录…</p>
                        </div>
                        <p v-if="store.loadingProviders" class="model-status" role="status">正在读取模型厂商…</p>
                        <p v-else-if="!loadingCatalogs && !showDefault && !showAuto && !groups.length" class="model-status" role="status">没有匹配的模型</p>
                    </div>
                    <p v-if="store.catalogError" class="model-status" role="status">{{ store.catalogError }}</p>
                </template>
            </section>
        </Teleport>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import ChevronDown from '@lucide/vue/dist/esm/icons/chevron-down.mjs';
import ChevronLeft from '@lucide/vue/dist/esm/icons/chevron-left.mjs';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import Search from '@lucide/vue/dist/esm/icons/search.mjs';
import Zap from '@lucide/vue/dist/esm/icons/zap.mjs';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
const open = ref(false);
const showingModels = ref(false);
const query = ref('');
const root = ref(null);
const trigger = ref(null);
const modelHeading = ref(null);
const search = ref(null);
const popover = ref(null);
const position = ref({});
const modelName = computed(() => store.auto ? '自动选择' : displayModelName(store.activeModel));
const effortOptions = computed(() => ['', ...store.supportedEfforts]);
const effortIndex = computed(() => effortOptions.value.indexOf(store.activeEffort));
const effortProgress = computed(() => effortIndex.value / (store.supportedEfforts.length || 1));
const effortStatus = computed(() => {
    if (store.catalogError) return store.catalogError;
    if (store.loadingProviders || loadingCatalogs.value) return '正在读取模型设置…';
    if (store.auto) return store.managedDirectory ? '根据任务和厂商可用名额选择模型' : '自动选择暂不可用';
    return store.activeModel ? '使用厂商默认思考设置' : '请选择模型';
});
const searchTerm = computed(() => query.value.trim().toLowerCase());
const showDefault = computed(() => '默认 服务端 default'.includes(searchTerm.value));
const showAuto = computed(() => store.managedDirectory && '自动选择 auto'.includes(searchTerm.value));
const loadingCatalogs = computed(() => Object.keys(store.loadingCatalogs).length > 0);
const groups = computed(() => store.providers.map(provider => {
    const matchesProvider = `${provider.label} ${provider.id}`.toLowerCase().includes(searchTerm.value);
    const models = store.modelsFor(provider.id).filter(model =>
        matchesProvider || `${displayModelName(model)} ${model.id}`.toLowerCase().includes(searchTerm.value));
    return { provider, models };
}).filter(({ models }) => models.length || !searchTerm.value));
const labels = { '': '默认', none: '关闭', minimal: '极低', low: '低', medium: '中', high: '高', xhigh: '很高', max: '最大' };

function displayModelName(model) {
    const label = model?.label || model?.id || '模型';
    const claude = /^claude-(sonnet|opus|haiku)-(\d+)-(\d+)$/.exec(label);
    if (!claude) return label;

    const [, family, major, minor] = claude;
    return `Claude ${family[0].toUpperCase()}${family.slice(1)} ${major}.${minor}`;
}

function effortLabel(value) {
    return labels[value] ?? value;
}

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
    query.value = '';
    positionPopover();
    store.loadSelectableCatalogs();
    nextTick(() => {
        const firstControl = window.matchMedia?.('(pointer: coarse)').matches
            ? popover.value?.querySelector('.model-back') : search.value;
        firstControl?.focus();
    });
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
    if (providerId ? !isSelected(providerId, modelId) : store.selection || store.auto) store.select(providerId, modelId);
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
    padding-inline-end: 20px;
}
.model-heading-icon, .model-heading-effort, .model-heading-arrow, .provider-label, .model-status { color: var(--picker-muted); }
.model-heading svg, .model-heading-effort { flex-shrink: 0; }
.model-heading:hover, .model-back:hover, .model-item:hover, .model-item[aria-pressed="true"] { background: var(--picker-hover); }
.effort-slider {
    --effort-thumb-size: 30px;
    --effort-thumb-radius: calc(var(--effort-thumb-size) / 2);
    display: grid; align-items: center; margin-top: 6px;
}
.effort-track {
    position: relative; grid-area: 1 / 1; height: 24px; overflow: hidden;
    border-radius: 999px; background: var(--picker-track); box-shadow: inset 0 0 0 1px var(--border-color-base);
    pointer-events: none;
}
.effort-track::before {
    content: ''; position: absolute; inset: 0 auto 0 0;
    width: calc(var(--effort-thumb-radius) + (100% - var(--effort-thumb-size)) * var(--effort-progress));
    background: var(--picker-accent);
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
    margin: 0; padding: 0; border: 0; border-radius: 999px; background: transparent; cursor: pointer;
}
.effort-input::-webkit-slider-thumb {
    appearance: none; box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size);
    border: 1px solid var(--picker-accent); border-radius: 50%; background: var(--bg-color-white);
    box-shadow: 0 0 0 1px color-mix(in srgb, var(--picker-accent) 35%, transparent);
}
.effort-input::-moz-range-thumb {
    box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size);
    border: 1px solid var(--picker-accent); border-radius: 50%; background: var(--bg-color-white);
    box-shadow: 0 0 0 1px color-mix(in srgb, var(--picker-accent) 35%, transparent);
}
.model-menu-title { display: flex; align-items: center; gap: .35rem; font-size: .84rem; font-weight: 600; }
.model-back { min-height: 28px; padding-inline: 5px; border-radius: 6px; }
.model-search {
    display: flex; align-items: center; gap: .5rem; padding: 0 .55rem; margin-top: .4rem;
    border: 1px solid var(--border-color-base); border-radius: 8px;
}
.model-search input {
    width: 100%; min-width: 0; min-height: 36px; padding: 0; border: 0; outline: none;
    background: transparent; color: inherit; font: inherit; font-size: max(16px, .85rem);
}
.model-search:focus-within, .effort-input:focus-visible, .model-heading:focus-visible,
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
.provider-label, .model-status { margin: .45rem .55rem .2rem; font-size: .75rem; }
</style>
