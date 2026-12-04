<template>
    <div class="workspace-page book-check">
        <header class="check-actions check-heading">
            <h1 class="activity-title">书稿检查</h1>
            <RouterLink :to="{ name: 'BookEdition' }">回查历史版本</RouterLink>
        </header>

        <form class="check-card" @submit.prevent="check">
            <label for="book-manifest">书稿清单 JSON</label>
            <textarea id="book-manifest" v-model="manifestText" rows="10" required
                :aria-invalid="manifestError ? 'true' : undefined"
                :aria-describedby="manifestError ? 'book-manifest-error' : undefined" spellcheck="false" />
            <p v-if="manifestError" id="book-manifest-error" class="check-error" role="alert">{{ manifestError }}</p>
            <div class="check-actions">
                <UiButton type="primary" native-type="submit" :loading="loading">检查书稿</UiButton>
                <UiButton :disabled="!checkedManifest" :loading="freezing" @click="freeze">冻结书稿</UiButton>
            </div>
        </form>

        <details v-if="manifest" class="check-card">
            <summary>导入已确认的章节标注</summary>
            <form class="import-form" @submit.prevent="merge">
                <label for="book-chapter">目标章节</label>
                <select id="book-chapter" v-model="chapterId" required>
                    <option value="" disabled>选择章稿和版本</option>
                    <option v-for="chapter in manifest.chapters" :key="chapter.chapterId" :value="chapter.chapterId">
                        {{ chapter.title }} · 草稿 {{ chapter.draftId }} · v{{ chapter.versionNo }}
                    </option>
                </select>
                <label for="book-facts">章节 facts JSON</label>
                <textarea id="book-facts" v-model="factsText" rows="5" spellcheck="false" required
                    :aria-invalid="importError ? 'true' : undefined"
                    :aria-describedby="importError ? 'book-facts-error' : undefined" />
                <p v-if="importError" id="book-facts-error" class="check-error" role="alert">{{ importError }}</p>
                <p class="check-note" role="status" aria-atomic="true">{{ importStatus }}</p>
                <div class="check-actions">
                    <UiButton size="small" native-type="submit">并入章节</UiButton>
                </div>
            </form>
        </details>

        <p v-if="requestError" class="check-error" role="alert">{{ requestError }}</p>
        <p class="check-status" role="status" aria-atomic="true">{{ status }}</p>
        <p v-if="freezeError" class="check-error" role="alert">{{ freezeError }}</p>
        <section v-if="receipt" class="check-card" aria-labelledby="book-frozen">
            <h2 id="book-frozen" role="status">已冻结《{{ receipt.manuscript.title }}》</h2>
            <RouterLink :to="{ name: 'BookEdition', params: { editionId: receipt.editionId } }">查看冻结回执</RouterLink>
        </section>

        <section v-if="report?.factConflicts?.length" class="check-card" aria-labelledby="book-fact-conflicts">
            <h2 id="book-fact-conflicts">跨章数值冲突</h2>
            <article v-for="(conflict, index) in report.factConflicts" :key="index" class="book-conflict">
                <h3>{{ conflict.factId }} · {{ conflict.scope }} · {{ conflict.unit }}</h3>
                <ul class="book-occurrences">
                    <li v-for="(item, occurrenceIndex) in conflict.occurrences" :key="occurrenceIndex">
                        <strong>{{ chapterName(item.chapterId) }} · {{ item.value }} {{ conflict.unit }}</strong>
                        <p class="check-note">草稿 {{ item.draftId }} · v{{ item.versionNo }} · 位置 {{ item.startOffset }}–{{ item.endOffset }}</p>
                        <blockquote>{{ item.quote }}</blockquote>
                    </li>
                </ul>
            </article>
        </section>

        <section v-if="report?.issues?.length" class="check-card" aria-labelledby="book-issues">
            <h2 id="book-issues">待处理问题</h2>
            <ul class="check-list">
                <li v-for="(item, index) in report.issues" :key="index">
                    <strong>{{ chapterName(item.chapterId) }}</strong> · {{ issueLabel(item.code) }}
                    <div v-if="item.referenceId" class="check-note">
                        关联项 {{ item.code?.startsWith('CHAPTER_') ? chapterName(item.referenceId) : item.referenceId }}
                    </div>
                    <div v-if="item.expected != null || item.actual != null" class="check-note">
                        预期 {{ item.expected ?? '—' }} · 当前 {{ item.actual ?? '—' }}
                    </div>
                    <UiButton v-if="directRecheck(item)" size="small" @click="openRecheck(item)">
                        对照前置章复验
                    </UiButton>
                </li>
            </ul>
        </section>

        <BookChapterRecheck v-if="selectedRecheck"
            :key="JSON.stringify([selectedRecheck.chapter.chapterId, selectedRecheck.source.chapterId, selectedRecheck.source.versionNo])"
            :book-id="manifest.bookId" :chapter="selectedRecheck.chapter" :source="selectedRecheck.source" />

        <section v-if="report?.terminologyFindings?.length" class="check-card" aria-labelledby="book-terminology">
            <h2 id="book-terminology">术语复查</h2>
            <ul class="check-list">
                <li v-for="(item, index) in report.terminologyFindings" :key="index">
                    {{ chapterName(item.chapterId) }} · v{{ item.versionNo }} ·
                    {{ item.code === 'DEPRECATED_TERM_FORM' ? '停用词形' : '未声明术语' }}「{{ item.text }}」
                </li>
            </ul>
        </section>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import BookChapterRecheck from './components/BookChapterRecheck.vue';
import { checkBookManuscript, freezeBookManuscript, mergeChapterFacts, parseBookManifest } from './_domain/book-manuscript.js';

const manifestText = ref('');
const manifestError = ref('');
const chapterId = ref('');
const factsText = ref('');
const importError = ref('');
const importStatus = ref('');
const requestError = ref('');
const loading = ref(false);
const report = ref(null);
const selectedRecheck = ref(null);
const checkedManifest = ref(null);
const freezing = ref(false);
const freezeError = ref('');
const receipt = ref(null);
let activeRequest;

const manifest = computed(() => {
    try {
        return parseBookManifest(manifestText.value);
    } catch {
        return null;
    }
});
const chapterTitles = computed(() => new Map(manifest.value?.chapters.map(chapter => [chapter.chapterId, chapter.title])));
const status = computed(() => {
    if (loading.value) return '正在检查书稿…';
    if (!report.value) return '';
    if (report.value.ready) return '书稿检查通过。';
    return `书稿检查未通过，${report.value.issues.length} 项待处理问题，${report.value.factConflicts.length} 组数值冲突。`;
});

watch(manifestText, () => {
    activeRequest = undefined;
    loading.value = false;
    report.value = null;
    selectedRecheck.value = null;
    checkedManifest.value = null;
    freezeError.value = '';
    requestError.value = '';
    manifestError.value = '';
    importError.value = '';
    importStatus.value = '';
    chapterId.value = '';
}, { flush: 'sync' });
watch([chapterId, factsText], () => {
    importError.value = '';
    importStatus.value = '';
}, { flush: 'sync' });
onBeforeUnmount(() => {
    activeRequest = undefined;
});

function chapterName(id) {
    return chapterTitles.value.get(id) || id;
}

function directRecheck(issue) {
    if (issue.code !== 'CHAPTER_CHANGED' || !/^\d+@\d+$/.test(issue.actual ?? '')) return null;
    const chapter = manifest.value?.chapters.find(item => item.chapterId === issue.chapterId);
    const source = manifest.value?.chapters.find(item => item.chapterId === issue.referenceId);
    const [draftId, versionNo] = issue.actual.split('@').map(Number);
    if (!chapter || source?.draftId !== draftId || !Number.isSafeInteger(versionNo) || versionNo < 1) return null;
    return { chapter, source: { ...source, versionNo } };
}

function openRecheck(issue) {
    selectedRecheck.value = directRecheck(issue);
}

function issueLabel(code) {
    return {
        DRAFT_UNAVAILABLE: '章稿不可访问',
        DRAFT_VERSION_CHANGED: '章稿版本已变化',
        DRAFT_EMPTY: '章稿正文为空',
        TERM_MISSING: '缺少共享术语',
        TERM_CHANGED: '共享术语已变化',
        CHAPTER_MISSING: '缺少前置章节',
        CHAPTER_ORDER: '前置章节顺序不符',
        CHAPTER_CHANGED: '前置章稿版本已变化',
        CHAPTER_RECHECK_REQUIRED: '前置章稿待复验',
        SOURCE_CHANGED: '共享来源版本已变化',
        EVIDENCE_REVIEW_REQUIRED: '章稿证据需要复查',
        FACT_VERSION_CHANGED: '数值标注版本已过期',
        FACT_ANCHOR_MISMATCH: '数值标注与原句位置不符',
        FACT_VALUE_MISSING: '原句缺少已标注的数值'
    }[code] || code;
}

function merge() {
    if (!manifest.value) return;
    const title = chapterName(chapterId.value);
    try {
        const result = mergeChapterFacts(manifest.value, chapterId.value, factsText.value);
        if (result.added) manifestText.value = JSON.stringify(result.manifest, null, 2);
        factsText.value = '';
        importStatus.value = result.added ? `已向「${title}」并入 ${result.added} 条标注。` : '这些标注已在清单中。';
    } catch (error) {
        importError.value = error.message;
    }
}

async function check() {
    if (loading.value) return;
    let payload;
    try {
        payload = parseBookManifest(manifestText.value);
    } catch (error) {
        manifestError.value = error.message;
        return;
    }
    const checking = Symbol();
    activeRequest = checking;
    loading.value = true;
    report.value = null;
    selectedRecheck.value = null;
    checkedManifest.value = null;
    freezeError.value = '';
    requestError.value = '';
    try {
        const result = await checkBookManuscript(payload);
        if (activeRequest !== checking) return;
        if (typeof result?.ready !== 'boolean' || !Array.isArray(result.issues) || !Array.isArray(result.factConflicts)) {
            throw new Error('书稿检查返回了无法读取的报告，请重试。');
        }
        report.value = result;
        if (result.ready) checkedManifest.value = payload;
    } catch (error) {
        if (activeRequest === checking) requestError.value = error?.message || '书稿检查失败，请重试。';
    } finally {
        if (activeRequest === checking) {
            activeRequest = undefined;
            loading.value = false;
        }
    }
}

async function freeze() {
    const snapshot = checkedManifest.value;
    if (!snapshot || freezing.value) return;
    freezing.value = true;
    freezeError.value = '';
    try {
        receipt.value = await freezeBookManuscript(snapshot);
    } catch (error) {
        const message = error?.message || '冻结书稿失败，请重新检查后重试。';
        if (checkedManifest.value === snapshot) {
            report.value = null;
            freezeError.value = message;
        } else {
            freezeError.value = `先前提交的清单冻结失败。${message}`;
        }
    } finally {
        if (checkedManifest.value === snapshot) checkedManifest.value = null;
        freezing.value = false;
    }
}
</script>

<style scoped>
.book-check { display: grid; gap: 0.85rem; max-width: 56rem; margin-inline: auto; overflow-wrap: anywhere; }
.activity-title { margin-block-end: 0; }
.check-card { min-width: 0; padding: 1rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.65rem; }
h2 { font-size: 1.1rem; margin: 0 0 0.55rem; }
h3 { font-size: 1rem; margin: 0 0 0.5rem; }
label, summary { font-weight: 600; }
summary { cursor: pointer; }
textarea, select {
    display: block;
    box-sizing: border-box;
    width: 100%;
    margin: 0.35rem 0 0.75rem;
    padding: 0.6rem;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.4rem;
    color: inherit;
    background: var(--bg-color-white, #fff);
    font: inherit;
}
textarea { resize: vertical; font-family: ui-monospace, monospace; }
.import-form { margin-block-start: 0.75rem; }
.check-actions { display: flex; flex-wrap: wrap; gap: 0.5rem; }
.check-heading { align-items: baseline; justify-content: space-between; }
.check-note, .check-error, .check-status { margin: 0.35rem 0; }
.check-note { color: var(--text-secondary, #636872); font-size: 0.85rem; }
.check-error { color: #9b302d; }
.check-note:empty, .check-status:empty { margin: 0; }
.book-conflict + .book-conflict { margin-block-start: 1rem; }
.book-occurrences { list-style: none; display: grid; grid-template-columns: repeat(auto-fit, minmax(min(18rem, 100%), 1fr)); gap: 0.65rem; padding: 0; margin: 0; }
.book-occurrences > li { min-width: 0; padding: 0.7rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.4rem; }
blockquote { margin: 0.4rem 0 0; white-space: pre-wrap; }
.check-list { padding-inline-start: 1.2rem; margin: 0; }
.check-list li + li { margin-block-start: 0.45rem; }
</style>
