<template>
    <div class="workspace-page book-edition">
        <header class="edition-actions edition-heading">
            <h1 class="activity-title">书稿历史版本</h1>
            <RouterLink :to="{ name: 'BookCheck' }">返回书稿检查</RouterLink>
        </header>

        <form class="edition-card" @submit.prevent="lookup">
            <label for="book-edition-id">书稿版本 ID</label>
            <input id="book-edition-id" v-model="input" autocomplete="off" spellcheck="false" required
                :aria-invalid="inputError ? 'true' : undefined"
                :aria-describedby="inputError ? 'book-edition-id-error' : undefined" />
            <p v-if="inputError" id="book-edition-id-error" class="edition-error" role="alert">{{ inputError }}</p>
            <UiButton type="primary" native-type="submit" :loading="loading">回查版本</UiButton>
        </form>

        <p class="edition-status" role="status" aria-atomic="true">{{ status }}</p>
        <p v-if="loadError" class="edition-error" role="alert">{{ loadError }}</p>

        <template v-if="edition">
            <section class="edition-card" aria-labelledby="frozen-manuscript">
                <h2 id="frozen-manuscript">{{ edition.manuscript.title }}</h2>
                <dl class="edition-meta">
                    <div><dt>版本 ID</dt><dd><code>{{ edition.editionId }}</code></dd></div>
                    <div><dt>Markdown SHA-256</dt><dd><code>{{ edition.sha256 }}</code></dd></div>
                </dl>
                <UiButton size="small" :loading="downloading" @click="download">下载冻结的 Markdown</UiButton>
                <p v-if="downloadError" class="edition-error" role="alert">{{ downloadError }}</p>
            </section>

            <section class="edition-card" aria-labelledby="frozen-chapters">
                <h2 id="frozen-chapters">冻结章节</h2>
                <details v-for="chapter in edition.manuscript.chapters" :key="chapter.chapterId" class="frozen-chapter">
                    <summary>{{ chapter.title }} · 草稿 {{ chapter.draftId }} · v{{ chapter.versionNo }}</summary>
                    <ul v-if="chapter.facts?.length" class="edition-list">
                        <li v-for="(fact, index) in chapter.facts" :key="index">
                            <strong>{{ fact.factId }} · {{ fact.scope }} · {{ fact.value }} {{ fact.unit }}</strong>
                            <blockquote>{{ fact.quote }}</blockquote>
                            <span class="edition-note">位置 {{ fact.startOffset }}–{{ fact.endOffset }}</span>
                        </li>
                    </ul>
                    <section v-if="evidenceByChapter.has(chapter.chapterId)" class="frozen-evidence">
                        <h3>审稿依据 · v{{ evidenceByChapter.get(chapter.chapterId).reviewedVersionNo ?? chapter.versionNo }}</h3>
                        <ul class="edition-list">
                            <li v-for="(claim, index) in evidenceByChapter.get(chapter.chapterId).claims" :key="index">
                                <blockquote>{{ claim.claim }}</blockquote>
                                <ul class="edition-list sources">
                                    <li v-for="(source, sourceIndex) in claim.evidence" :key="sourceIndex">
                                        <span class="edition-note">{{ source.sourceId }} · {{ source.version }}<template v-if="source.locator"> · {{ source.locator }}</template></span>
                                        <blockquote>{{ source.quote }}</blockquote>
                                    </li>
                                </ul>
                            </li>
                        </ul>
                    </section>
                    <p v-if="!chapter.facts?.length && !evidenceByChapter.has(chapter.chapterId)" class="edition-note">本章没有已保存的数值标注或审稿依据。</p>
                </details>
            </section>

            <details class="edition-card">
                <summary>冻结回执 JSON</summary>
                <pre>{{ receiptJson }}</pre>
            </details>
        </template>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import UiButton from '@/components/ui/UiButton.vue';
import { bookEditionId, getBookEdition, getBookEditionMarkdown } from './_domain/book-manuscript.js';

const route = useRoute();
const router = useRouter();
const input = ref('');
const inputError = ref('');
const loadError = ref('');
const downloadError = ref('');
const loading = ref(false);
const downloading = ref(false);
const edition = ref(null);
let activeRead;

const evidenceByChapter = computed(() => new Map(edition.value?.chapterEvidence?.map(item => [item.chapterId, item])));
const receiptJson = computed(() => edition.value ? JSON.stringify(edition.value, null, 2) : '');
const status = computed(() => {
    if (loading.value) return '正在回查书稿版本…';
    if (downloading.value) return '正在读取冻结的 Markdown…';
    return edition.value ? '已载入冻结版本。' : '';
});

watch(() => route.params.editionId, id => {
    input.value = id || '';
    inputError.value = '';
    load(id);
}, { immediate: true });
watch(input, () => { inputError.value = ''; });
onBeforeUnmount(() => {
    activeRead = undefined;
    edition.value = null;
});

async function lookup() {
    let id;
    try {
        id = bookEditionId(input.value);
    } catch (error) {
        inputError.value = error.message;
        return;
    }
    if (id === route.params.editionId) {
        await load(id);
    } else {
        await router.push({ name: 'BookEdition', params: { editionId: id } });
    }
}

async function load(value) {
    const read = Symbol();
    activeRead = read;
    edition.value = null;
    loadError.value = '';
    downloadError.value = '';
    loading.value = Boolean(value);
    downloading.value = false;
    if (!value) return;

    try {
        const result = await getBookEdition(value);
        if (activeRead === read) edition.value = result;
    } catch (error) {
        if (activeRead === read) loadError.value = error?.message || '该书稿版本暂无法读取。';
    } finally {
        if (activeRead === read) loading.value = false;
    }
}

async function download() {
    const snapshot = edition.value;
    if (!snapshot || downloading.value) return;
    downloading.value = true;
    downloadError.value = '';
    try {
        const blob = await getBookEditionMarkdown(snapshot.editionId);
        if (edition.value !== snapshot) return;
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `book-${snapshot.editionId}.md`;
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) {
        if (edition.value === snapshot) downloadError.value = error?.message || '下载失败，请重试。';
    } finally {
        if (edition.value === snapshot) downloading.value = false;
    }
}
</script>

<style scoped>
.book-edition { display: grid; gap: 0.85rem; max-width: 56rem; margin-inline: auto; overflow-wrap: anywhere; }
.activity-title { margin-block-end: 0; }
.edition-actions { display: flex; flex-wrap: wrap; gap: 0.5rem; }
.edition-heading { align-items: baseline; justify-content: space-between; }
.edition-card { min-width: 0; padding: 1rem; border: 1px solid var(--border-color, #d9dce0); border-radius: 0.65rem; }
h2 { font-size: 1.1rem; margin: 0 0 0.6rem; }
h3 { font-size: 0.95rem; margin: 0.55rem 0 0.3rem; }
label, summary, dt { font-weight: 600; }
summary { cursor: pointer; }
input {
    display: block;
    width: 100%;
    box-sizing: border-box;
    margin: 0.35rem 0 0.75rem;
    padding: 0.6rem;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.4rem;
    color: inherit;
    background: var(--bg-color-white, #fff);
    font: inherit;
}
.edition-note { color: var(--text-secondary, #636872); font-size: 0.85rem; }
.edition-error { color: #9b302d; }
.edition-status:empty { margin: 0; }
.edition-meta { display: grid; gap: 0.55rem; margin-block: 0.6rem; }
dd { margin: 0.2rem 0 0; }
.frozen-chapter { padding-block: 0.55rem; border-block-start: 1px solid var(--border-color, #d9dce0); }
.edition-list { padding-inline-start: 1.2rem; margin: 0.45rem 0; }
.edition-list li + li { margin-block-start: 0.45rem; }
blockquote { white-space: pre-wrap; margin: 0.25rem 0; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
