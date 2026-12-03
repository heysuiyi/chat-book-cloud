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
                role="dialog" aria-label="模型与思考强度" @keydown.esc="handleEscape">
                <header class="model-header">
                    <span>当前模型</span>
                    <strong>{{ modelName }}</strong>
                </header>
                <fieldset v-if="store.supportedEfforts.length" class="effort-options">
                    <legend>思考强度</legend>
                    <label v-for="effort in effortOptions" :key="effort" class="effort-option">
                        <input type="radio" :name="effortGroup" :value="effort"
                            :checked="store.activeEffort === effort" @change="store.selectEffort(effort)" />
                        <span>{{ effortLabel(effort) }}</span>
                    </label>
                </fieldset>
                <p v-else-if="store.activeModel" class="model-status">使用厂商默认思考设置</p>

                <label class="model-search">
                    <Search :size="16" aria-hidden="true" />
                    <input ref="search" v-model="query" type="search" placeholder="搜索模型或厂商" aria-label="搜索模型或厂商" />
                </label>

                <div class="model-list" aria-label="可选模型">
                    <button v-if="showDefault" type="button" class="model-item" :aria-pressed="!store.selection" @click="choose()">
                        <span>服务端默认</span><Check v-if="!store.selection" :size="15" aria-hidden="true" />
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
                    <p v-else-if="!loadingCatalogs && !showDefault && !groups.length" class="model-status" role="status">没有匹配的模型</p>
                </div>
                <p v-if="store.catalogError" class="model-status" role="status">{{ store.catalogError }}</p>
            </section>
        </Teleport>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId } from 'vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import ChevronDown from '@lucide/vue/dist/esm/icons/chevron-down.mjs';
import Search from '@lucide/vue/dist/esm/icons/search.mjs';
import Zap from '@lucide/vue/dist/esm/icons/zap.mjs';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
const open = ref(false);
const query = ref('');
const root = ref(null);
const trigger = ref(null);
const search = ref(null);
const popover = ref(null);
const position = ref({});
const effortGroup = useId();
const modelName = computed(() => displayModelName(store.activeModel));
const effortOptions = computed(() => ['', ...store.supportedEfforts]);
const searchTerm = computed(() => query.value.trim().toLowerCase());
const showDefault = computed(() => '默认 服务端 default'.includes(searchTerm.value));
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
    const width = Math.min(336, viewportWidth - margin * 2);
    const left = Math.max(margin, Math.min(anchor.right - width, viewportWidth - width - margin));
    const above = anchor.top - margin - gap;
    const below = viewportHeight - anchor.bottom - margin - gap;
    const placeAbove = above >= 360 || above >= below;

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

    query.value = '';
    positionPopover();
    store.loadSelectableCatalogs();
    if (!window.matchMedia?.('(pointer: coarse)').matches) {
        nextTick(() => search.value?.focus());
    }
}

function handleEscape(event) {
    if (!open.value) return;

    event.preventDefault();
    event.stopPropagation();
    open.value = false;
    nextTick(() => trigger.value?.focus());
}

function choose(providerId, modelId) {
    if (providerId ? isSelected(providerId, modelId) : !store.selection) return;
    store.select(providerId, modelId);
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
.model-trigger, .model-item {
    display: flex; align-items: center; gap: .45rem; border: 0; background: transparent;
    color: inherit; cursor: pointer; font: inherit;
}
.model-trigger {
    max-width: min(55vw, 18rem); min-height: 34px; padding: 0 .55rem;
    border-radius: 999px; font-size: var(--chat-ui-font-size, .84rem);
}
.model-trigger svg, .model-item svg { flex-shrink: 0; }
.model-trigger-label { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-trigger-effort, .model-header > span, .provider-label, .model-status { color: var(--text-color-secondary, #65717a); }
.model-trigger-effort { font-size: .75rem; white-space: nowrap; }
.model-trigger:hover, .model-trigger[aria-expanded="true"], .model-item:hover, .model-item[aria-pressed="true"] {
    background: var(--bg-color-hover, #edf5f4);
}
.model-popover {
    position: fixed; z-index: 100; box-sizing: border-box; padding: .75rem;
    overflow: auto; overscroll-behavior: contain;
    border: 1px solid var(--border-color, #d8e3e2); border-radius: 14px;
    background: var(--bg-color-white, #fff); box-shadow: 0 12px 32px #22363826;
    color: var(--text-color, #283340);
}
.model-header {
    display: flex; align-items: baseline; justify-content: space-between; gap: .75rem;
    font-size: .81rem; padding: .3rem .35rem;
}
.model-header > span { flex: none; }
.model-header strong { overflow-wrap: anywhere; text-align: right; }
.effort-options { padding: 0; margin: .65rem .35rem .85rem; min-width: 0; border: 0; }
.effort-options legend { margin-bottom: .35rem; padding: 0; font-size: .75rem; }
.effort-option { position: relative; display: inline-flex; margin: 0 .25rem .25rem 0; cursor: pointer; }
.effort-option input { position: absolute; width: 1px; height: 1px; opacity: 0; }
.effort-option span {
    display: grid; place-items: center; min-width: 2rem; min-height: 32px; padding-inline: .55rem;
    border: 1px solid var(--border-color, #d8e3e2); border-radius: 8px; font-size: .76rem;
}
.effort-option input:checked + span {
    background: var(--bg-color-hover, #edf5f4); color: var(--color-primary-active, #147e79);
    border-color: currentColor; font-weight: 600;
}
.model-search {
    display: flex; align-items: center; gap: .5rem; padding: 0 .55rem; margin-top: .4rem;
    border: 1px solid var(--border-color, #d8e3e2); border-radius: 8px;
}
.model-search input {
    width: 100%; min-width: 0; min-height: 36px; padding: 0; border: 0; outline: none;
    background: transparent; color: inherit; font: inherit; font-size: max(16px, .85rem);
}
.model-search:focus-within, .effort-option input:focus-visible + span,
.model-item:focus-visible, .model-trigger:focus-visible {
    outline: 2px solid var(--color-primary-active, #147e79); outline-offset: 2px;
}
.model-list { max-height: min(32dvh, 16rem); overflow-y: auto; overscroll-behavior: contain; margin-top: .5rem; }
.model-item {
    box-sizing: border-box; width: 100%; justify-content: space-between; min-height: 36px;
    padding: .35rem .55rem; border-radius: 7px; text-align: left; font-size: .83rem;
}
.model-item span { overflow-wrap: anywhere; }
.model-item:disabled { opacity: .55; cursor: default; }
.provider-label, .model-status { margin: .45rem .55rem .2rem; font-size: .75rem; }
</style>
