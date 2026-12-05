<template>
    <UiButton ref="trigger" text size="small" aria-haspopup="dialog" :disabled="disabled || !instruction.trim()"
        @click="open = true">{{ suggested ? '选择项目资料' : '项目资料' }}</UiButton>

    <UiOverlay v-if="open" v-model="open" title="项目候选" width="34rem" :close-on-click-modal="false">
        <p class="project-goal">{{ goal }}</p>
        <p>基于 v{{ target?.versionNo }} 草稿</p>
        <template v-if="saved">
            <p role="status">候选 v{{ saved.versionNo }} 已保存，可以采用或继续审阅。</p>
        </template>
        <template v-else-if="preview">
            <template v-if="preview.candidate">
                <h3>{{ preview.candidate.title }}</h3>
                <pre class="candidate-content">{{ preview.candidate.content }}</pre>
                <ul v-if="preview.review?.findings?.length" class="project-findings" aria-label="审稿结论">
                    <li v-for="(finding, index) in preview.review.findings" :key="index">
                        <strong>{{ reviewLabels[finding.status] || finding.status }}</strong> · {{ finding.claim }}
                        <p>{{ finding.explanation }}</p>
                        <p v-for="reference in finding.evidence" :key="reference.sourceId">{{ reference.locator }}</p>
                    </li>
                </ul>
            </template>
            <p v-else role="status">{{ collectionLabels[preview.collection.status] }}</p>
            <details v-if="preview.evidence?.length">
                <summary>查看取证原文</summary>
                <div v-for="source in preview.evidence" :key="source.sourceId">
                    <p>{{ source.locator }} · {{ source.version }}</p>
                    <pre class="source-excerpt">{{ source.excerpt }}</pre>
                </div>
            </details>
        </template>
        <label v-else class="file-picker">
            项目文本资料
            <input type="file" multiple accept=".md,.txt,.vue,.js,.ts,.json,.csv,.html,.css"
                :disabled="readingFiles || !!store.projectCandidatePhase" @change="selectFiles" />
        </label>
        <p v-if="readingFiles || store.projectCandidatePhase === 'preparing'" role="status">正在准备候选与审稿报告…</p>
        <p v-if="store.projectCandidatePhase === 'confirming'" role="status">正在保存待采用版本…</p>
        <p v-if="error || store.projectCandidateError" role="alert">{{ error || store.projectCandidateError }}</p>

        <template #footer>
            <UiButton :disabled="store.projectCandidatePhase === 'confirming' || store.adoptingCandidate"
                @click="open = false">{{ saved ? '关闭' : '取消' }}</UiButton>
            <UiButton v-if="saved && canAdopt" type="primary" :loading="store.adoptingCandidate"
                :disabled="store.revisingDraft" @click="adopt">采用候选</UiButton>
            <UiButton v-else-if="store.projectCandidate?.confirmationId && !saved" type="primary"
                :loading="store.projectCandidatePhase === 'confirming'" :disabled="store.revisingDraft"
                @click="save">确认保存</UiButton>
            <UiButton v-else-if="!preview" type="primary" :disabled="!files.length || readingFiles || store.revisingDraft"
                @click="prepare">生成预览</UiButton>
        </template>
    </UiOverlay>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';

const props = defineProps({ instruction: { type: String, required: true }, disabled: Boolean, suggested: Boolean });
const store = useAgentStudioStore();
const shown = ref(false);
const trigger = ref(null);
const goal = ref('');
const target = ref(null);
const files = ref([]);
const readingFiles = ref(false);
const error = ref('');
const saved = ref(null);
let activeDialog;
const preview = computed(() => store.projectCandidate?.preview);
const canAdopt = computed(() => saved.value && store.candidateDraft?.draftId === saved.value.draftId
    && store.candidateDraft?.versionNo === saved.value.versionNo);
const reviewLabels = { SUPPORTED: '有依据', INSUFFICIENT: '依据不足', MISSING: '缺少依据' };
const collectionLabels = {
    INSUFFICIENT: '资料不足，未生成候选。',
    REPEATED_REQUEST: '取证遇到重复请求，未生成候选。',
    BUDGET_EXHAUSTED: '取证达到预算，未生成候选。'
};

function clear() {
    activeDialog = null;
    shown.value = false;
    files.value = [];
    readingFiles.value = false;
    error.value = '';
    saved.value = null;
    target.value = null;
}

const open = computed({
    get: () => shown.value,
    set(value) {
        if (value) {
            activeDialog = Symbol('project candidate');
            goal.value = props.instruction.trim();
            target.value = { sessionId: store.sessionId, draftId: store.draft?.draftId, versionNo: store.draft?.versionNo };
            shown.value = true;
        } else if (store.projectCandidatePhase !== 'confirming' && !store.adoptingCandidate) {
            store.cancelProjectCandidate();
            clear();
            nextTick(() => trigger.value?.$el?.focus());
        }
    }
});

watch(() => store.sessionId, () => {
    store.cancelProjectCandidate();
    clear();
});

onBeforeUnmount(() => {
    activeDialog = null;
    store.cancelProjectCandidate();
});

function selectFiles(event) {
    files.value = Array.from(event.target.files || []);
    error.value = '';
}

async function prepare() {
    if (!files.value.length || readingFiles.value || store.revisingDraft) return;
    const run = activeDialog;
    const { sessionId, draftId, versionNo } = target.value;
    const requestedGoal = goal.value;
    readingFiles.value = true;
    error.value = '';
    try {
        const snapshot = await Promise.all(files.value.map(async file => ({
            path: file.webkitRelativePath || file.name,
            text: await file.text()
        })));
        if (activeDialog !== run) return;
        if (store.sessionId !== sessionId || store.draft?.draftId !== draftId || store.draft?.versionNo !== versionNo) {
            error.value = '草稿版本已变化，请关闭后重新选择资料。';
            return;
        }
        await store.prepareProjectCandidate({
            projectId: String(sessionId),
            files: snapshot,
            plan: { ...store.writingNotebook?.plan, goal: requestedGoal }
        });
    } catch (failure) {
        if (activeDialog === run) error.value = failure?.message || '无法读取所选文本资料。';
    } finally {
        if (activeDialog === run) readingFiles.value = false;
    }
}

async function save() {
    const run = activeDialog;
    const confirmed = await store.confirmProjectCandidate();
    if (activeDialog === run && confirmed) saved.value = confirmed;
}

async function adopt() {
    const run = activeDialog;
    await store.adoptCandidateVersion();
    if (activeDialog === run && !canAdopt.value) open.value = false;
}
</script>

<style scoped>
.project-goal { font-weight: 600; overflow-wrap: anywhere; }
.file-picker { display: grid; gap: 0.5rem; }
.file-picker input { max-width: 100%; }
.candidate-content, .source-excerpt {
    font: inherit;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    padding: 0.75rem;
    border-radius: 0.5rem;
    background: var(--bg-color-page, #f5f6f8);
}
.candidate-content { max-height: 16rem; overflow: auto; }
.project-findings { padding-inline-start: 1.25rem; }
.project-findings p { margin: 0.25rem 0 0.75rem; overflow-wrap: anywhere; }
</style>
