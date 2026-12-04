<template>
    <section class="evidence-review" aria-labelledby="draft-evidence-title">
        <h3 id="draft-evidence-title">证据审稿</h3>
        <div class="review-actions">
            <UiButton size="small" @click="addSource" :disabled="locked">添加资料摘录</UiButton>
            <UiButton size="small" type="primary" :loading="store.draftReviewPhase === 'reviewing'"
                :disabled="!canReview" @click="store.reviewCurrentDraft(sources, archiveForBook)">审稿</UiButton>
        </div>
        <label class="archive-choice"><input type="checkbox" v-model="archiveForBook" :disabled="locked" />存为书稿依据</label>
        <fieldset v-for="(source, index) in evidence" :key="source.key" :disabled="locked" class="review-source">
            <legend>资料摘录</legend>
            <div class="source-fields">
                <label>资料名称或 ID<input v-model.trim="source.sourceId" required /></label>
                <label>版本<input v-model.trim="source.version" required /></label>
                <label>来源位置（选填）<input v-model.trim="source.locator" placeholder="第 4 页或链接" /></label>
            </div>
            <label>原文摘录<textarea v-model="source.excerpt" rows="3" required /></label>
            <UiButton size="small" text @click="evidence.splice(index, 1)">移除这条资料</UiButton>
        </fieldset>
        <p v-if="evidence.length && !validSources" class="review-note">请填写资料名称、版本和原文摘录，资料名称须唯一。</p>

        <p role="status" class="review-status">{{ progress }}</p>
        <p v-if="store.draftReviewError" role="alert" class="review-error">{{ store.draftReviewError }}</p>

        <section v-if="report" class="review-result" aria-label="审稿结果">
            <h4>审稿结果 <span class="review-note">v{{ report.baseVersionNo }}</span></h4>
            <p v-if="report.archiveId" class="review-note">{{ report.findings.length ? '已保存为本版书稿依据。' : '已保存本版复查记录。' }}</p>
            <p v-else-if="store.draftReview.archiveForBook" class="review-note">本次审稿缺少可存档的证据项。</p>
            <p v-if="evidenceChanged" class="review-note">资料已编辑，请重新审稿后提交修复。</p>
            <p v-if="!report.findings.length" class="review-note">本次审稿未报告可核实的断言。</p>
            <ol v-else class="finding-list">
                <li v-for="finding in report.findings" :key="`${finding.startOffset}-${finding.endOffset}`">
                    <div class="finding-meta">
                        <span :class="['finding-status', { supported: finding.status === 'SUPPORTED' }]">
                            {{ supportLabel(finding.status) }}
                        </span>
                        <span class="review-note">正文第 {{ sourceLine(finding) }} 行</span>
                    </div>
                    <blockquote>{{ finding.claim }}</blockquote>
                    <p>{{ finding.explanation }}</p>
                    <ul v-if="finding.evidence?.length" class="evidence-quotes">
                        <li v-for="(item, index) in finding.evidence" :key="index">
                            <span class="review-note">{{ item.sourceId }} · {{ item.version }}<template v-if="item.locator"> · {{ item.locator }}</template></span>
                            <q>{{ item.quote }}</q>
                        </li>
                    </ul>
                    <UiButton v-if="['MISSING', 'INSUFFICIENT'].includes(finding.status)" size="small"
                        :disabled="locked || evidenceChanged" :aria-expanded="selected === finding"
                        @click="selectFinding(finding)">定点修复</UiButton>
                    <form v-if="selected === finding" class="replacement-form" @submit.prevent="submitRepair">
                        <label>替换文字<textarea v-model="replacement" rows="3" :disabled="locked" required /></label>
                        <UiButton size="small" type="primary" native-type="submit" :disabled="!canRepair"
                            :loading="store.draftReviewPhase === 'repairing'">提交复验</UiButton>
                    </form>
                </li>
            </ol>
        </section>

        <section v-if="repair" class="review-result" aria-label="复验结果">
            <h4>复验差异 <span class="review-note">基于 v{{ repair.baseVersionNo }}</span></h4>
            <dl class="repair-diff">
                <div class="diff-before"><dt>原文</dt><dd>{{ repair.change.before }}</dd></div>
                <div class="diff-after"><dt>替换后</dt><dd>{{ repair.change.after }}</dd></div>
            </dl>
            <ul v-if="repair.review?.findings?.length" class="recheck-findings">
                <li v-for="(finding, index) in repair.review.findings" :key="index">
                    <strong>{{ supportLabel(finding.status) }}</strong>
                    <blockquote>{{ finding.claim }}</blockquote>
                    <p>{{ finding.explanation }}</p>
                </li>
            </ul>
        </section>
    </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';

const store = useAgentStudioStore();
const evidence = ref([]);
const archiveForBook = ref(false);
let sourceKey = 0;
const selected = ref(null);
const replacement = ref('');
const locked = computed(() => store.revisingDraft || store.loadingSession);
const sources = computed(() => evidence.value.map(({ sourceId, version, locator, excerpt }) =>
    ({ sourceId, version, locator: locator || null, excerpt })));
const validSources = computed(() => sources.value.every(source => source.sourceId && source.version && source.excerpt.trim())
    && new Set(sources.value.map(source => source.sourceId)).size === sources.value.length);
const canReview = computed(() => !locked.value && store.draft?.versionNo && store.draft.content?.trim() && validSources.value);
const report = computed(() => {
    const current = store.draftReview?.report;
    return current?.draftId === store.draft?.draftId && current?.baseVersionNo === store.draft?.versionNo ? current : null;
});
const evidenceChanged = computed(() => !!report.value
    && JSON.stringify(sources.value) !== JSON.stringify(store.draftReview.evidence));
const canRepair = computed(() => !locked.value && report.value && !evidenceChanged.value
    && selected.value && replacement.value.trim() && replacement.value.trim() !== selected.value.claim.trim());
const repair = computed(() => {
    const result = store.draftRepair;
    if (!result || result.draftId !== store.draft?.draftId) return null;
    return [result.baseVersionNo, result.candidateVersionNo].includes(store.draft.versionNo) ? result : null;
});
const repairStatus = computed(() => {
    const result = repair.value;
    if (!result) return '';
    if (result.candidateVersionNo && result.candidateVersionNo === store.draft?.versionNo) {
        return `已采用 v${result.candidateVersionNo}`;
    }
    if (result.status === 'VERIFIED' && result.candidateVersionNo) {
        return store.candidateDraft?.versionNo === result.candidateVersionNo
            ? `复验通过 · 候选 v${result.candidateVersionNo} 待采用`
            : `复验通过 · 已保存候选 v${result.candidateVersionNo}`;
    }
    return result.status === 'TARGET_NOT_CHECKED' ? '复验未覆盖完整替换文字，请调整后再试。' : '复验未通过，请检查相关断言和证据。';
});
const progress = computed(() => {
    if (store.draftReviewPhase === 'reviewing') return '正在审稿…';
    if (store.draftReviewPhase === 'repairing') return '正在复验…';
    return repairStatus.value || (report.value ? `审稿完成，报告 ${report.value.findings.length} 条断言。` : '');
});

watch(report, () => {
    selected.value = null;
    replacement.value = '';
});

function addSource() {
    evidence.value.push({ key: ++sourceKey, sourceId: '', version: '', locator: '', excerpt: '' });
}

function supportLabel(status) {
    return { SUPPORTED: '证据充分', INSUFFICIENT: '证据不足', MISSING: '待补证' }[status] || '待检查';
}

function sourceLine(finding) {
    return store.draft.content.slice(0, finding.startOffset).split(/\r\n|\r|\n/).length;
}

function selectFinding(finding) {
    selected.value = selected.value === finding ? null : finding;
    replacement.value = selected.value?.claim || '';
}

function submitRepair() {
    if (canRepair.value) store.repairDraftFinding(selected.value, replacement.value);
}
</script>

<style scoped>
.evidence-review { margin-block-start: 1rem; padding-block-start: 0.75rem; border-block-start: 1px solid var(--border-color, #d9dce0); }
h3, h4 { margin: 0 0 0.55rem; }
.review-actions, .finding-meta { display: flex; align-items: center; flex-wrap: wrap; gap: 0.5rem; }
.review-source { min-width: 0; margin: 0.75rem 0 0; padding: 0.6rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.4rem; }
.source-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(10rem, 100%), 1fr)); gap: 0.5rem; }
label { display: block; margin-block-end: 0.5rem; }
input, textarea {
    display: block;
    width: 100%;
    min-width: 0;
    margin-block-start: 0.25rem;
    padding: 0.35rem 0.45rem;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.35rem;
    background: transparent;
    color: inherit;
    font: inherit;
    box-sizing: border-box;
}
textarea { resize: vertical; }
.archive-choice { display: inline-flex; align-items: center; gap: 0.4rem; margin-block-start: 0.5rem; }
.archive-choice input { width: auto; margin: 0; }
.review-note { color: var(--text-secondary, #636872); font-size: 0.85rem; }
.review-status, .review-error { margin: 0.45rem 0; }
.review-status:empty { margin: 0; }
.review-error { color: #9b302d; }
.review-result { margin-block-start: 0.75rem; }
.finding-list { list-style: none; margin: 0; padding: 0; }
.finding-list > li { padding: 0.65rem 0; border-block-start: 1px solid var(--border-color, #d9dce0); }
.finding-status { color: #8a4a06; font-weight: 600; }
.finding-status.supported { color: #21634a; }
blockquote { margin: 0.4rem 0; padding-inline-start: 0.6rem; border-inline-start: 2px solid var(--border-color, #d9dce0); }
blockquote, q, dd { white-space: pre-wrap; overflow-wrap: anywhere; }
.evidence-quotes { margin-block-end: 0.4rem; }
q { display: block; }
.replacement-form { margin-block-start: 0.55rem; }
.repair-diff { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(12rem, 100%), 1fr)); gap: 0.5rem; }
.repair-diff > div { min-width: 0; padding: 0.6rem; border-radius: 0.35rem; }
.diff-before { background: #fdf2ef; color: #7a352e; }
.diff-after { background: #edf7f1; color: #255741; }
dt { font-weight: 600; }
dd { margin: 0.3rem 0 0; }
.recheck-findings { padding-inline-start: 1.2rem; }
</style>
