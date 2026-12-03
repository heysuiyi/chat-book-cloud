<template>
    <div ref="root" class="model-control" @keydown.esc.stop.prevent="back">
        <button ref="trigger" type="button" class="model-trigger" aria-haspopup="dialog"
            :aria-expanded="Boolean(panel)" aria-label="模型和思考强度" :title="triggerTitle" @click="toggle">
            <Zap v-if="!panel" :size="14" fill="currentColor" aria-hidden="true" />
            <span class="model-trigger-label">{{ panel === 'effort' ? '选择模型' : modelName }}</span>
            <span v-if="panel !== 'effort' && store.supportedEfforts.length" class="model-trigger-effort">{{ effortLabel(store.activeEffort) }}</span>
        </button>
        <section v-if="panel" class="model-popover" role="dialog" :aria-label="panel === 'effort' ? '思考强度' : '选择模型'">
            <template v-if="panel === 'effort'">
                <button ref="modelButton" type="button" class="model-heading" @click="showModels">
                    <Zap class="model-heading-icon" :size="15" aria-hidden="true" />
                    <span class="model-heading-selection">
                        <span>{{ modelName }}</span>
                        <span v-if="store.supportedEfforts.length" class="model-heading-effort">{{ effortLabel(store.activeEffort) }}</span>
                        <ChevronRight :size="14" aria-hidden="true" />
                    </span>
                </button>
                <template v-if="store.supportedEfforts.length">
                    <div class="effort-slider" :style="{ '--effort-progress': effortIndex / (effortOptions.length - 1) }">
                        <div class="effort-track" aria-hidden="true">
                            <div class="effort-ticks">
                                <span v-for="effort in effortOptions" :key="effort"></span>
                            </div>
                        </div>
                        <input class="effort-input" type="range" min="0" :max="effortOptions.length - 1"
                            :value="effortIndex" aria-label="思考强度" :aria-valuetext="effortLabel(store.activeEffort)" @input="changeEffort" />
                    </div>
                </template>
                <p v-else class="muted">{{ store.loadingProviders ? '正在读取模型设置…' : '当前模型使用厂商默认思考设置。' }}</p>
            </template>
            <template v-else>
                <div class="list-heading">
                    <button ref="backButton" type="button" class="back-button" aria-label="返回思考强度" @click="back">
                        <ChevronLeft :size="18" aria-hidden="true" />
                    </button>
                    <strong>选择模型</strong>
                </div>
                <div class="model-list">
                    <button type="button" class="model-item" :aria-pressed="!store.selection" @click="choose()">
                        <span class="default-choice">默认<small>使用服务端默认模型</small></span><Check v-if="!store.selection" :size="16" aria-hidden="true" />
                    </button>
                    <div v-for="provider in store.providers" :key="provider.id">
                        <p class="provider-label">{{ provider.label }}<span v-if="!provider.configured"> · 未配置密钥</span></p>
                        <button v-for="model in store.modelsFor(provider.id)" :key="model.id" type="button" class="model-item"
                            :disabled="!provider.configured" :aria-pressed="isSelected(provider.id, model.id)" @click="choose(provider.id, model.id)">
                            <span>{{ displayModelName(model) }}</span><Check v-if="isSelected(provider.id, model.id)" :size="16" aria-hidden="true" />
                        </button>
                    </div>
                </div>
                <p v-if="store.catalogError" class="muted" role="status">{{ store.catalogError }}</p>
            </template>
        </section>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import ChevronLeft from '@lucide/vue/dist/esm/icons/chevron-left.mjs';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import Zap from '@lucide/vue/dist/esm/icons/zap.mjs';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
const panels = ref([]);
const root = ref(null);
const trigger = ref(null);
const modelButton = ref(null);
const backButton = ref(null);
const panel = computed(() => panels.value.at(-1));
const modelName = computed(() => displayModelName(store.activeModel));
const triggerTitle = computed(() => `${modelName.value} · 思考强度${effortLabel(store.activeEffort)}`);
const effortOptions = computed(() => ['', ...store.supportedEfforts]);
const effortIndex = computed(() => Math.max(0, effortOptions.value.indexOf(store.activeEffort)));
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

function close() {
    panels.value = [];
}

function toggle() {
    if (panel.value) {
        close();
        return;
    }
    panels.value.push('effort');
    store.ensureProviders().then(() => {
        const id = store.activeProvider?.id;
        if (id) store.loadCatalog(id);
    });
    nextTick(() => modelButton.value?.focus());
}

function showModels() {
    panels.value.push('models');
    store.loadSelectableCatalogs();
    nextTick(() => backButton.value?.focus());
}

function back() {
    panels.value.pop();
    nextTick(() => (panel.value ? modelButton.value : trigger.value)?.focus());
}

function choose(providerId, modelId) {
    store.select(providerId, modelId);
    back();
}

function isSelected(providerId, modelId) {
    return store.selection?.providerId === providerId && store.selection?.modelId === modelId;
}

function changeEffort(event) {
    store.selectEffort(effortOptions.value[Number(event.target.value)]);
}

function closeOutside(event) {
    if (panel.value && !root.value?.contains(event.target)) close();
}

onMounted(() => document.addEventListener('pointerdown', closeOutside));
onBeforeUnmount(() => document.removeEventListener('pointerdown', closeOutside));
</script>

<style scoped>
.model-control { position: relative; min-width: 0; }
.model-trigger, .model-heading, .back-button, .model-item {
    border: 0; color: inherit; background: transparent; font: inherit; cursor: pointer;
}
.model-trigger {
    max-width: min(55vw, 18rem); min-height: 30px; display: flex; align-items: center; gap: .6rem;
    padding: 0 .35rem; border-radius: .45rem; color: var(--text-color, #283340);
    font: 500 .85rem/1.25 var(--font-family-base, system-ui, sans-serif);
}
.model-trigger-label { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-trigger-effort { flex: none; color: var(--text-color-secondary); font-size: .75rem; white-space: nowrap; }
.model-trigger:hover, .model-trigger[aria-expanded="true"] { color: var(--color-primary-active); }
@media (pointer: coarse) {
    .model-trigger { min-height: 36px; }
}
.model-item span, .model-heading span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-heading svg, .model-item svg { flex-shrink: 0; }
.muted, .provider-label { color: var(--text-secondary, #65717a); }
.model-popover {
    position: absolute; right: 0; bottom: calc(100% + .55rem); z-index: 20;
    width: min(320px, 80vw); padding: 12px 15px; box-sizing: border-box;
    border: 1px solid var(--border-color, #d8e3e2); border-radius: 18px;
    background: var(--bg-color-white, #fff); box-shadow: 0 8px 30px #22363820; color: var(--text-color, #283340);
}
.model-heading, .model-item { display: flex; width: 100%; align-items: center; gap: .4rem; }
.model-item { justify-content: space-between; }
.model-heading, .model-item, .back-button { padding: .45rem .5rem; border-radius: .4rem; text-align: left; }
.model-heading { padding-inline: 0; font-weight: 600; }
.model-heading-icon { color: var(--primary-color, #147e79); }
.model-heading .model-heading-selection {
    display: flex; flex: 1; min-width: 0; align-items: center; justify-content: center; gap: .3rem;
    padding-inline-end: 15px;
}
.model-heading-effort { flex: none; color: var(--text-color-secondary, #65717a); font-size: .8em; }
.model-heading:hover, .model-item:hover, .model-item[aria-pressed="true"], .back-button:hover { background: var(--bg-color-hover, #edf5f4); }
.model-item:disabled { opacity: .5; cursor: default; }
.effort-slider {
    --effort-thumb-size: 34px;
    --effort-thumb-radius: calc(var(--effort-thumb-size) / 2);
    position: relative; display: grid; align-items: center; margin-top: .2rem;
}
.effort-track {
    position: relative; grid-area: 1 / 1; height: 28px; overflow: hidden; border-radius: 999px;
    background: var(--bg-color-hover, #edf5f4);
    box-shadow: inset 0 0 0 1px var(--border-color, #d8e3e2);
    pointer-events: none;
}
.effort-track::before {
    content: ''; position: absolute; inset: 0 auto 0 0;
    width: calc(var(--effort-thumb-radius) + (100% - var(--effort-thumb-size)) * var(--effort-progress));
    background-color: #9874dc;
    background-image: radial-gradient(circle at 8px 7px, #ffffff80 1px, transparent 1.5px),
        radial-gradient(circle at 22px 20px, #ffffff90 1.3px, transparent 1.8px);
    background-size: 41px 28px, 57px 28px;
}
.effort-ticks {
    position: absolute; inset: 0 var(--effort-thumb-radius);
    display: flex; align-items: center; justify-content: space-between;
}
.effort-ticks span {
    width: 4px; height: 4px; margin-inline: -2px; border-radius: 50%;
    background: var(--text-color, #283340); opacity: .4;
}
.effort-input {
    appearance: none; grid-area: 1 / 1; position: relative; width: 100%; min-width: 0; height: 38px;
    margin: 0; padding: 0; border: 0; border-radius: 999px; background: transparent; cursor: pointer;
}
.effort-input::-webkit-slider-thumb {
    appearance: none; box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size);
    border: 1px solid #0002; border-radius: 50%; background: #fff; box-shadow: 0 1px 3px #0003;
}
.effort-input::-moz-range-thumb {
    box-sizing: border-box; width: var(--effort-thumb-size); height: var(--effort-thumb-size);
    border: 1px solid #0002; border-radius: 50%; background: #fff; box-shadow: 0 1px 3px #0003;
}
.effort-input:focus-visible { outline: 2px solid var(--primary-color, #147e79); outline-offset: 2px; }
.list-heading { display: flex; align-items: center; gap: .4rem; }
.model-list { max-height: min(46vh, 20rem); overflow-y: auto; margin-block: .25rem; }
.provider-label, .muted { font-size: .78rem; margin: .55rem .5rem .3rem; }
.model-trigger { gap: 5px; border-radius: 999px; padding-inline: 8px; }
.model-trigger[aria-expanded="true"] { background: var(--bg-color-hover, #edf5f4); }
.model-heading-icon { color: #9874dc; fill: currentColor; }
.model-item { min-height: 36px; border-radius: 10px; }
.default-choice { display: grid; gap: 2px; }
.default-choice small { color: var(--text-color-secondary, #65717a); }
.effort-input:hover::-webkit-slider-thumb { border-color: #9874dc; }
.effort-input:hover::-moz-range-thumb { border-color: #9874dc; }
</style>
