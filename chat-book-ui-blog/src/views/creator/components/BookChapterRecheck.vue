<template>
    <section class="recheck-card" aria-labelledby="book-chapter-recheck">
        <h2 id="book-chapter-recheck">复验「{{ chapter.title }}」v{{ chapter.versionNo }}</h2>
        <p>前置章节「{{ source.title }}」v{{ source.versionNo }}</p>
        <form @submit.prevent="loadSource">
            <label for="book-recheck-context">复验上下文 JSON</label>
            <textarea id="book-recheck-context" ref="contextInput" v-model="contextText" rows="5" required
                aria-describedby="book-recheck-context-hint" spellcheck="false" />
            <p id="book-recheck-context-hint">提供生成时的 book、本章 sessionId 和 planVersion。</p>
            <UiButton native-type="submit" :disabled="Boolean(busy)" :loading="busy === 'source'">加载前置章原文</UiButton>
        </form>

        <form v-if="sourceDraft" @submit.prevent="recheck">
            <label for="book-recheck-source">选择连续的原文摘录</label>
            <textarea id="book-recheck-source" ref="sourceInput" :value="sourceDraft.content" rows="10" readonly spellcheck="false"
                @select="selectionChanged" />
            <UiButton native-type="submit" type="primary" :disabled="Boolean(busy)" :loading="busy === 'review'">提交复验</UiButton>
        </form>

        <p v-if="error" class="recheck-error" role="alert">{{ error }}</p>
        <p role="status">{{ busy === 'source' ? '正在读取前置章稿…' : busy === 'review' ? '正在复验章稿…' : '' }}</p>
        <section v-if="receipt" aria-label="章稿复验结果">
            <h3>草稿 {{ receipt.report.draftId }} · v{{ receipt.report.baseVersionNo }} 复验结果</h3>
            <p v-if="!receipt.report.findings.length">未返回与本次摘录相关的断言。</p>
            <ul v-else>
                <li v-for="(finding, index) in receipt.report.findings" :key="index">
                    <strong>{{ findingLabel(finding.status) }}</strong>
                    <blockquote>{{ finding.claim }}</blockquote>
                    <p>{{ finding.explanation }} · 正文位置 {{ finding.startOffset }}–{{ finding.endOffset }}</p>
                    <blockquote v-for="(item, quoteIndex) in finding.evidence" :key="quoteIndex">
                        {{ item.quote }} <small>· 前置版 v{{ item.version }} · {{ item.locator }}</small>
                    </blockquote>
                </li>
            </ul>
        </section>
    </section>
</template>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { chapterReviewSelection, chapterReviewTarget, getChapterReviewSource, recheckBookChapter } from '../_domain/book-manuscript.js';

const props = defineProps({
    bookId: { type: String, required: true },
    chapter: { type: Object, required: true },
    source: { type: Object, required: true }
});

const contextText = ref('');
const contextInput = ref(null);
const sourceInput = ref(null);
const sourceDraft = ref(null);
const receipt = ref(null);
const error = ref('');
const busy = ref('');
let activeRequest;
let submittedSelection;

onMounted(() => contextInput.value?.focus());
onBeforeUnmount(() => { activeRequest = undefined; });
watch(contextText, () => {
    activeRequest = undefined;
    busy.value = '';
    sourceDraft.value = null;
    resetReport();
}, { flush: 'sync' });

function resetReport() {
    if (busy.value === 'review') {
        activeRequest = undefined;
        busy.value = '';
    }
    receipt.value = null;
    error.value = '';
    submittedSelection = undefined;
}

function selectionChanged({ target }) {
    if (submittedSelection?.[0] === target.selectionStart && submittedSelection[1] === target.selectionEnd) return;
    resetReport();
}

function reference() {
    const { chapterId, draftId, versionNo } = props.source;
    return { chapterId, draftId, versionNo };
}

async function run(stage, action) {
    if (busy.value) return;
    const token = Symbol();
    activeRequest = token;
    busy.value = stage;
    error.value = '';
    receipt.value = null;
    try {
        await action(chapterReviewTarget(contextText.value, props.bookId, props.chapter), token);
    } catch (failure) {
        if (activeRequest === token) error.value = failure?.message || '章稿复验失败，请重试。';
    } finally {
        if (activeRequest === token) {
            activeRequest = undefined;
            busy.value = '';
        }
    }
}

function loadSource() {
    return run('source', async (target, token) => {
        const source = reference();
        sourceDraft.value = null;
        const result = await getChapterReviewSource(target, source);
        if (activeRequest !== token) return;
        if (result?.chapterId !== source.chapterId || result.draftId !== source.draftId
            || result.versionNo !== source.versionNo || typeof result.content !== 'string' || !result.content.trim()) {
            throw new Error('返回的前置章稿与本次检查的版本不符，请重新检查书稿。');
        }
        sourceDraft.value = result;
        await nextTick();
        if (activeRequest === token) sourceInput.value?.focus();
    });
}

function recheck() {
    return run('review', async (target, token) => {
        const input = sourceInput.value;
        submittedSelection = [input.selectionStart, input.selectionEnd];
        const range = chapterReviewSelection(sourceDraft.value.content, input.selectionStart, input.selectionEnd);
        const result = await recheckBookChapter(target, { ...reference(), ...range });
        if (activeRequest !== token) return;
        if (result?.bookId !== props.bookId || result.chapterId !== target.chapterId
            || result.report?.draftId !== target.draftId || result.report.baseVersionNo !== target.baseVersionNo
            || !Array.isArray(result.report.findings)) {
            throw new Error('复验报告与目标章稿版本不符，请重新检查书稿。');
        }
        receipt.value = result;
    });
}

function findingLabel(status) {
    return { SUPPORTED: '有依据', INSUFFICIENT: '依据不足', MISSING: '缺少依据' }[status] || status;
}
</script>

<style scoped>
.recheck-card { min-width: 0; padding: 1rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.65rem; }
h2 { font-size: 1.1rem; margin: 0; }
h3 { font-size: 1rem; }
p { margin: 0.35rem 0; }
p:empty { margin: 0; }
form { margin-block-start: 0.8rem; }
label { font-weight: 600; }
textarea {
    display: block; box-sizing: border-box; width: 100%; margin: 0.35rem 0;
    padding: 0.6rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.4rem;
    color: inherit; background: var(--bg-color-white, #fff); font: inherit; resize: vertical;
}
blockquote { margin: 0.35rem 0; white-space: pre-wrap; }
.recheck-error { color: var(--danger-color, #9b302d); }
</style>
