<template>
    <section v-if="!checking && !dismissed" v-show="!store.generatingDraft" ref="panel" tabindex="-1"
        class="tool-approval" aria-labelledby="tool-approval-title">
        <h2 id="tool-approval-title">{{ confirmDeletion ? '再次确认删除草稿' : proposal.title }}</h2>
        <p v-if="confirmDeletion">删除后，这篇文章将从草稿箱移除。</p>
        <p v-if="proposal.article?.title">{{ proposal.article.title }}</p>
        <p v-if="proposal.draftVersion">当前草稿 v{{ proposal.draftVersion }}</p>
        <p v-if="proposal.candidateVersionNo">拟采用 v{{ proposal.candidateVersionNo }}</p>
        <p v-if="proposal.planVersion && !proposal.draftVersion">写作计划 v{{ proposal.planVersion }}</p>
        <p v-if="proposal.instruction">{{ proposal.instruction }}</p>
        <details v-if="proposal.markdown && ['save_writing_plan', 'update_writing_plan'].includes(proposal.tool)">
            <summary>{{ proposal.tool === 'update_writing_plan' ? '查看修改后的计划' : '查看拟保存的计划' }}</summary>
            <pre class="plan-preview">{{ proposal.markdown }}</pre>
        </details>
        <p v-if="proposal.editMode">{{ proposal.editMode === 'POLISH' ? '润色' : '改写并校验' }}</p>
        <p v-if="requiresFiles">使用所选资料生成并保存候选版本。</p>
        <p v-if="proposal.repair">将「{{ proposal.repair.target.claim }}」替换为「{{ proposal.repair.replacement }}」</p>
        <template v-if="proposal.preciseEdit">
            <p>原文</p>
            <pre class="plan-preview">{{ proposal.preciseEdit.originalText }}</pre>
            <p>修改后</p>
            <pre v-if="proposal.preciseEdit.replacement" class="plan-preview">{{ proposal.preciseEdit.replacement }}</pre>
            <p v-else>删除这段原文</p>
        </template>
        <p v-if="proposal.review?.archiveForBook">审稿结果将归档到书稿。</p>
        <details v-if="proposal.review?.evidence?.length">
            <summary>查看本次审稿引用的资料</summary>
            <div v-for="source in proposal.review.evidence" :key="source.sourceId">
                <h3>{{ source.locator }}</h3>
                <p>{{ source.excerpt }}</p>
            </div>
        </details>
        <ul v-if="proposal.facts?.length">
            <li v-for="fact in proposal.facts" :key="fact.factId">{{ fact.description || fact.factId }}</li>
        </ul>
        <p v-if="proposal.plan?.goal">{{ proposal.plan.goal }}</p>
        <p v-if="proposal.plan?.audience">读者 · {{ proposal.plan.audience }}</p>
        <ol v-if="proposal.plan?.outline?.length">
            <li v-for="(item, index) in proposal.plan.outline" :key="index">{{ item }}</li>
        </ol>
        <details v-if="additionalDetails.length">
            <summary>查看其余写作计划</summary>
            <div v-for="group in additionalDetails" :key="group.label">
                <h3>{{ group.label }}</h3>
                <ul><li v-for="(item, index) in group.items" :key="index">{{ item }}</li></ul>
            </div>
        </details>
        <label v-if="requiresFiles">
            本次允许读取的项目资料
            <input type="file" multiple accept=".md,.txt,.vue,.js,.ts,.json,.csv,.html,.css"
                :disabled="busy" @change="files = Array.from($event.target.files)" />
        </label>
        <p v-if="busy" role="status">正在处理工具请求…</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <div class="approval-actions">
            <UiButton :disabled="busy" @click="decide(false)">继续讨论</UiButton>
            <UiButton type="primary" :disabled="busy || (requiresFiles && !files.length)" @click="decide(true)">
                {{ confirmDeletion ? '确认删除' : proposal.tool === 'start_article_draft' ? '确认生成' : '允许本次操作' }}
            </UiButton>
        </div>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { isAgentToolAvailable } from '@/views/creator/_domain/agent.js';

const props = defineProps({ proposal: { type: Object, required: true } });
const store = useAgentStudioStore();
const busy = ref(false);
const panel = ref(null);
defineExpose({ busy, focus: () => panel.value?.focus() });
const checking = ref(true);
const dismissed = ref(false);
const error = ref('');
const confirmDeletion = ref(false);
const files = ref([]);
let unmounted = false;
const requiresFiles = computed(() => props.proposal.tool === 'revise_with_project_files');
const additionalDetails = computed(() => [
    { label: '素材', items: props.proposal.plan?.materials },
    { label: '写作要求', items: props.proposal.plan?.styleRules },
    { label: '待核实问题', items: props.proposal.plan?.openQuestions }
].filter(group => group.items?.length));

onMounted(async () => {
    const { sessionId, approvalId } = props.proposal;
    try {
        dismissed.value = !await isAgentToolAvailable({ sessionId, approvalId });
    } catch (failure) {
        error.value = failure?.message || '无法查询本次授权状态';
    } finally {
        checking.value = false;
    }
});

onBeforeUnmount(() => { unmounted = true; });

async function decide(approved) {
    if (busy.value || checking.value || (approved && requiresFiles.value && !files.value.length)) return;
    const proposal = props.proposal;
    busy.value = true;
    error.value = '';
    try {
        const sources = approved && requiresFiles.value ? await Promise.all(files.value.map(async file => ({
            path: file.webkitRelativePath || file.name,
            text: await file.text()
        }))) : undefined;
        if (unmounted) return;
        const result = await store.decideWorkspaceTool(proposal, approved, sources, confirmDeletion.value);
        if (result?.requiresSecondConfirmation) {
            confirmDeletion.value = true;
        } else if (result && (!approved || proposal.tool !== 'start_article_draft')) {
            dismissed.value = true;
        }
    } catch (failure) {
        error.value = failure?.message || '无法处理本次工具授权，请重试';
    } finally {
        busy.value = false;
    }
}
</script>

<style scoped>
.tool-approval {
    display: grid;
    gap: 8px;
    max-height: 36vh;
    overflow: auto;
    padding: 12px 16px;
    border: 1px solid var(--border-color-base);
    border-radius: 14px;
    background: var(--bg-color-white);
    color: var(--text-color-primary);
}

.tool-approval :is(h2, h3, p, ol, ul) { margin-block: 0; }
.tool-approval h2 { font-size: 1rem; }
.tool-approval h3 { font-size: 0.95rem; }
.plan-preview { white-space: pre-wrap; overflow-wrap: anywhere; }
.approval-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
</style>
