<template>
    <details class="fact-panel">
        <summary>书稿数值标注</summary>
        <form @submit.prevent="propose">
            <p class="fact-note">跨章比较需要沿用相同的事实 ID、口径和单位。</p>
            <fieldset v-for="(entry, index) in entries" :key="entry.key" class="fact-entry" :disabled="locked">
                <legend>事实目录条目 {{ index + 1 }}</legend>
                <div class="fact-fields">
                    <label>事实 ID<input v-model.trim="entry.factId" placeholder="p95-latency" required /></label>
                    <label>口径<input v-model.trim="entry.scope" placeholder="第 1 次固定负载实验" required /></label>
                    <label>单位<input v-model.trim="entry.unit" placeholder="ms" required /></label>
                </div>
                <label>适用说明<textarea v-model.trim="entry.description" rows="2" required /></label>
                <UiButton v-if="entries.length > 1" size="small" text @click="entries.splice(index, 1)">移除条目</UiButton>
            </fieldset>
            <p v-if="!uniqueEntries" class="fact-note">事实 ID、口径和单位的组合须唯一。</p>
            <div class="fact-actions">
                <UiButton size="small" :disabled="locked" @click="addEntry">添加事实</UiButton>
                <UiButton size="small" type="primary" native-type="submit" :disabled="!canPropose"
                    :loading="store.draftFactProposalLoading">提议数值标注</UiButton>
            </div>
        </form>

        <p class="fact-status" role="status" aria-atomic="true">{{ status }}</p>
        <p v-if="store.draftFactProposalError" class="fact-error" role="alert">{{ store.draftFactProposalError }}</p>

        <section v-if="report && !catalogueChanged" aria-label="数值标注提议">
            <ul v-if="report.proposals.length" class="fact-proposals">
                <li v-for="(proposal, index) in report.proposals" :key="index">
                    <label class="fact-choice">
                        <input type="checkbox" v-model="confirmed" :value="index" :disabled="locked" />
                        <span>确认 {{ proposal.factId }} · {{ proposal.value }} {{ proposal.unit }} · {{ proposal.scope }}</span>
                    </label>
                    <p class="fact-note">正文第 {{ sourceLine(proposal) }} 行</p>
                    <blockquote>{{ proposal.quote }}</blockquote>
                </li>
            </ul>
            <details v-if="report.rejected.length" class="fact-rejections">
                <summary>未通过定位检查的条目（{{ report.rejected.length }}）</summary>
                <ul>
                    <li v-for="(item, index) in report.rejected" :key="index">
                        {{ rejectionLabel(item?.reason) }}
                    </li>
                </ul>
            </details>
            <div v-if="exportJson" class="fact-export">
                <label>已确认的章节 facts JSON<textarea readonly rows="5" :value="exportJson" /></label>
                <div class="fact-actions">
                    <UiButton size="small" :disabled="locked" @click="copyFacts">复制已确认标注</UiButton>
                    <RouterLink class="fact-note" :to="{ name: 'BookCheck' }">前往书稿检查导入</RouterLink>
                </div>
                <p v-if="copyMessage" class="fact-note" role="status">{{ copyMessage }}</p>
            </div>
        </section>
    </details>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';

const store = useAgentStudioStore();
const entries = ref([]);
const confirmed = ref([]);
const copyMessage = ref('');
let entryKey = 0;

function addEntry() {
    entries.value.push({ key: ++entryKey, factId: '', scope: '', unit: '', description: '' });
}
addEntry();

const locked = computed(() => store.revisingDraft || store.loadingSession);
const catalogue = computed(() => entries.value.map(({ factId, scope, unit, description }) =>
    ({ factId, scope, unit, description })));
const uniqueEntries = computed(() => new Set(catalogue.value.map(({ factId, scope, unit }) =>
    JSON.stringify([factId, scope, unit]))).size === catalogue.value.length);
const canPropose = computed(() => !locked.value && store.draft?.versionNo && store.draft.content?.trim()
    && uniqueEntries.value && catalogue.value.every(fact => Object.values(fact).every(Boolean)));

const report = computed(() => {
    const current = store.draftFactProposal?.report;
    return !store.loadingSession && current && current.draftId === store.draft?.draftId
        && current.versionNo === store.draft.versionNo ? current : null;
});
const catalogueChanged = computed(() => !!report.value
    && JSON.stringify(catalogue.value) !== JSON.stringify(store.draftFactProposal.catalogue));
const exportJson = computed(() => {
    if (!report.value || catalogueChanged.value || !confirmed.value.length) return '';
    const selected = report.value.proposals.filter((_, index) => confirmed.value.includes(index));
    return JSON.stringify(selected.map(({ factId, scope, unit, value, versionNo, startOffset, endOffset, quote }) =>
        ({ factId, scope, unit, value, versionNo, startOffset, endOffset, quote })), null, 2);
});
const status = computed(() => {
    if (store.draftFactProposalLoading) return '正在查找数值标注…';
    if (catalogueChanged.value) return '事实目录已修改，请重新提议。';
    if (!report.value) return '';
    return report.value.proposals.length
        ? `v${report.value.versionNo} 有 ${report.value.proposals.length} 条提议，请逐条核对。`
        : `v${report.value.versionNo} 没有可供确认的标注。`;
});

watch([report, catalogue], () => {
    confirmed.value = [];
});
watch(exportJson, () => {
    copyMessage.value = '';
});

function propose() {
    if (canPropose.value) store.proposeCurrentDraftFacts(catalogue.value);
}

function sourceLine(proposal) {
    return store.draft.content.slice(0, proposal.startOffset).split(/\r\n|\r|\n/).length;
}

function rejectionLabel(reason) {
    return {
        UNKNOWN_FACT: '事实、口径或单位未登记',
        QUOTE_NOT_FOUND: '正文中找不到原句',
        QUOTE_AMBIGUOUS: '正文中有多处相同原句',
        VALUE_NOT_IN_QUOTE: '原句中找不到完整数值'
    }[reason] || '该条目无法定位';
}

async function copyFacts() {
    const text = exportJson.value;
    if (!text || locked.value) return;
    try {
        await navigator.clipboard.writeText(text);
        if (text === exportJson.value) copyMessage.value = '已复制确认的标注。';
    } catch {
        if (text === exportJson.value) copyMessage.value = '无法使用剪贴板，请从上方文本框手动复制。';
    }
}
</script>

<style scoped>
.fact-panel { margin-block-start: 1rem; padding-block-start: 0.75rem; border-block-start: 1px solid var(--border-color, #d9dce0); }
summary { cursor: pointer; font-weight: 600; }
.fact-note { color: var(--text-secondary, #636872); font-size: 0.85rem; margin: 0.4rem 0; }
.fact-error { color: #9b302d; }
.fact-entry { min-width: 0; margin: 0.65rem 0; padding: 0.6rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.4rem; }
.fact-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(9rem, 100%), 1fr)); gap: 0.5rem; }
label { display: block; min-width: 0; margin-block-end: 0.45rem; }
input:not([type="checkbox"]), textarea {
    display: block;
    width: 100%;
    min-width: 0;
    box-sizing: border-box;
    margin-block-start: 0.22rem;
    padding: 0.35rem 0.45rem;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.35rem;
    color: inherit;
    background: transparent;
    font: inherit;
}
textarea { resize: vertical; }
.fact-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 0.5rem; }
.fact-status:empty { margin: 0; }
.fact-proposals { padding: 0; margin: 0.5rem 0; list-style: none; }
.fact-proposals > li { padding-block: 0.55rem; border-block-start: 1px solid var(--border-color, #d9dce0); }
.fact-choice { display: flex; align-items: baseline; gap: 0.45rem; overflow-wrap: anywhere; }
blockquote {
    margin: 0.4rem 0 0.2rem;
    padding-inline-start: 0.65rem;
    border-inline-start: 2px solid var(--border-color, #d9dce0);
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}
.fact-export { margin-block-start: 0.65rem; }
.fact-export textarea { font-family: ui-monospace, monospace; }
.fact-rejections { margin-block: 0.5rem; }
</style>
