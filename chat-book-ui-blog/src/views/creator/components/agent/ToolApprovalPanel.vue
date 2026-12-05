<template>
    <section class="tool-approval" aria-labelledby="tool-approval-title">
        <h2 id="tool-approval-title">根据当前讨论生成文章草稿？</h2>
        <p>{{ proposal.plan.goal }}</p>
        <p v-if="proposal.plan.audience">读者 · {{ proposal.plan.audience }}</p>
        <ol v-if="proposal.plan.outline?.length">
            <li v-for="(item, index) in proposal.plan.outline" :key="index">{{ item }}</li>
        </ol>
        <details v-if="additionalDetails.length">
            <summary>查看其余写作计划</summary>
            <div v-for="group in additionalDetails" :key="group.label">
                <h3>{{ group.label }}</h3>
                <ul><li v-for="(item, index) in group.items" :key="index">{{ item }}</li></ul>
            </div>
        </details>
        <p v-if="error" role="alert">{{ error }}</p>
        <div class="approval-actions">
            <UiButton :disabled="busy || checking" @click="decide(false)">继续讨论</UiButton>
            <UiButton type="primary" :disabled="busy || checking" @click="decide(true)">{{ proposal.title }}</UiButton>
        </div>
    </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { isAgentToolAvailable } from '@/views/creator/_domain/agent.js';

const props = defineProps({ proposal: { type: Object, required: true } });
const emit = defineEmits(['deciding', 'decided']);
const store = useAgentStudioStore();
const busy = ref(false);
const checking = ref(true);
const error = ref('');
const additionalDetails = computed(() => [
    { label: '素材', items: props.proposal.plan.materials },
    { label: '写作要求', items: props.proposal.plan.styleRules },
    { label: '待核实问题', items: props.proposal.plan.openQuestions }
].filter(group => group.items?.length));

onMounted(async () => {
    const { sessionId, approvalId } = props.proposal;
    try {
        if (!await isAgentToolAvailable({ sessionId, approvalId })) emit('decided', approvalId);
    } catch (failure) {
        error.value = failure?.message || '无法查询本次授权状态';
    } finally {
        checking.value = false;
    }
});

async function decide(approved) {
    if (busy.value || checking.value) return;
    const proposal = props.proposal;
    busy.value = true;
    error.value = '';
    emit('deciding', proposal.approvalId);
    try {
        if (await store.decideDraftTool(proposal, approved)) {
            emit('decided', proposal.approvalId);
        }
    } catch (failure) {
        error.value = failure?.message || '无法处理本次工具授权，请重试';
    } finally {
        busy.value = false;
        emit('deciding', null);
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
.approval-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
</style>
