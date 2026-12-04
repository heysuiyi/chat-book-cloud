<template>
    <details v-if="store.writingNotebook?.mode === 'WRITING' && store.draft?.draftId" class="draft-revision">
        <summary>审稿与修改草稿 <span>当前 v{{ store.draft.versionNo }}</span></summary>
        <div class="revision-body">
            <form @submit.prevent="submit('POLISH')">
                <label for="revision-instruction">修改要求</label>
                <textarea id="revision-instruction" v-model="instruction" rows="3" maxlength="1200" required />
                <div class="revision-actions">
                    <UiButton native-type="submit" size="small" :disabled="!canSubmit">
                        单次润色
                    </UiButton>
                    <UiButton size="small" type="primary" :disabled="!canSubmit" @click="submit('REWRITE')">
                        改写并校验
                    </UiButton>
                </div>
            </form>
            <p v-if="store.optimizingDraft" role="status">正在生成候选版本…</p>
            <DraftEvidenceReviewPanel />
            <DraftFactProposalPanel />
            <section v-if="store.candidateDraft" class="candidate">
                <h3>{{ store.candidateDraft.title }}</h3>
                <p>候选 v{{ store.candidateDraft.versionNo }} · 基于 v{{ store.candidateDraft.baseVersionNo }}</p>
                <p v-if="store.candidateDraft.summary">{{ store.candidateDraft.summary }}</p>
                <RichTextViewer :html="candidateHtml" variant="article" />
                <div class="revision-actions">
                    <UiButton size="small" :disabled="store.revisingDraft" @click="store.rejectCandidateVersion">
                        放弃候选
                    </UiButton>
                    <UiButton size="small" type="primary" :loading="store.adoptingCandidate" :disabled="store.revisingDraft"
                        @click="store.adoptCandidateVersion">采用候选</UiButton>
                </div>
            </section>
        </div>
    </details>
</template>

<script setup>
import { computed, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import DraftEvidenceReviewPanel from './DraftEvidenceReviewPanel.vue';
import DraftFactProposalPanel from './DraftFactProposalPanel.vue';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';

const store = useAgentStudioStore();
const instruction = ref('');
const canSubmit = computed(() => instruction.value.trim() && store.draft?.versionNo
    && !store.revisingDraft);
const candidateHtml = computed(() => buildRichTextHtml(store.candidateDraft?.content || '', 'markdown'));

function submit(editMode) {
    if (canSubmit.value) {
        store.optimizeCurrentDraft(instruction.value, editMode);
    }
}
</script>

<style scoped>
.draft-revision {
    margin: 0 1.25rem 0.5rem;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.625rem;
}
summary { cursor: pointer; padding: 0.65rem 0.9rem; }
summary span { margin-inline-start: 0.5rem; color: var(--text-secondary, #636872); font-size: 0.85rem; }
.revision-body { max-height: min(45vh, 24rem); overflow: auto; padding: 0 0.9rem 0.8rem; }
label { display: block; margin-block-end: 0.35rem; }
textarea {
    width: 100%;
    box-sizing: border-box;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.375rem;
    background: transparent;
    color: inherit;
    padding: 0.4rem;
    font: inherit;
    resize: vertical;
}
.revision-actions { display: flex; flex-wrap: wrap; gap: 0.5rem; margin-block-start: 0.5rem; }
.candidate { margin-block-start: 1rem; border-block-start: 1px solid var(--border-color, #d9dce0); }
</style>
