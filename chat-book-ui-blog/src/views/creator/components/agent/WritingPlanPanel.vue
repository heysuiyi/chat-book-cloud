<template>
    <Teleport v-if="actionTarget && store.sessionId && notebook && !isWriting && store.hasMessages" :to="actionTarget">
        <UiButton class="composer-plan-action" size="small" text :loading="generating"
            :aria-label="notebook.plan ? '按对话更新大纲' : '生成大纲'"
            :title="notebook.plan ? '按对话更新大纲' : '生成大纲'"
            :disabled="busy || dirty || outdated || store.chatting || store.loadingSession || store.deletingSessionId === store.sessionId"
            @click="generate">
            <UiIcon aria-hidden="true"><List /></UiIcon>
            <span class="composer-plan-label">{{ notebook.plan ? '更新大纲' : '生成大纲' }}</span>
        </UiButton>
    </Teleport>
    <p v-if="notice && !notebook?.plan" role="status">{{ notice }}</p>
    <details v-if="store.sessionId && notebook?.plan" ref="planDetails" class="writing-plan" :key="store.sessionId">
        <summary>
            写作计划
            <span>{{ isWriting ? '写作' : '聊天' }}{{ notebook.planVersion ? ' · v' + notebook.planVersion : '' }}</span>
        </summary>
        <section class="plan-body">
            <div class="plan-fields">
                <label>写作目标<input v-model="form.goal" :readonly="isWriting" /></label>
                <label>目标读者<input v-model="form.audience" :readonly="isWriting" /></label>
                <label v-for="field in listFields" :key="field.key">
                    {{ field.label }}
                    <textarea v-model="form[field.key]" :readonly="isWriting" rows="2" />
                </label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="!isWriting" class="plan-actions">
                <UiButton v-if="outdated" size="small" @click="loadPlan">读取最新计划</UiButton>
                <UiButton size="small" :disabled="busy || !dirty || outdated" @click="save">保存修改</UiButton>
                <UiButton size="small" type="primary"
                    :disabled="busy || dirty || outdated || store.chatting || !notebook.planVersion || !form.goal.trim()"
                    @click="confirm">确认 v{{ notebook.planVersion }} 并进入写作</UiButton>
            </div>
        </section>
    </details>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { List } from '@/components/ui/icons.js';

defineProps({ actionTarget: Object });
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { useAgentModelsStore } from '@/store/agentModels.js';
import { confirmAgentWritingPlan, generateAgentWritingPlan, saveAgentWritingPlan } from '@/views/creator/_domain/agent.js';

const store = useAgentStudioStore();
const generating = defineModel('generating', { default: false });
const planDetails = ref(null);
const notebook = computed(() => store.writingNotebook);
const isWriting = computed(() => notebook.value?.mode === 'WRITING');
const listFields = [
    { key: 'outline', label: '大纲（每行一项）' },
    { key: 'materials', label: '素材（每行一项）' },
    { key: 'styleRules', label: '风格要求（每行一项）' },
    { key: 'openQuestions', label: '待确认问题（每行一项）' }
];

function editablePlan(plan = {}) {
    return {
        goal: plan?.goal ?? '',
        audience: plan?.audience ?? '',
        ...Object.fromEntries(listFields.map(({ key }) => [key, plan?.[key]?.join('\n') ?? '']))
    };
}

const form = ref(editablePlan());
const baseline = ref(editablePlan());
const baseVersion = ref(0);
const busy = ref(false);
const notice = ref('');
const dirty = computed(() => JSON.stringify(form.value) !== JSON.stringify(baseline.value));
const outdated = computed(() => Boolean(notebook.value && notebook.value.planVersion !== baseVersion.value));

function loadPlan() {
    const next = editablePlan(notebook.value?.plan);
    form.value = { ...next };
    baseline.value = next;
    baseVersion.value = notebook.value?.planVersion ?? 0;
    notice.value = '';
}

watch(() => store.sessionId, loadPlan, { immediate: true });
watch(notebook, async (next, previous) => {
    if (!dirty.value || isWriting.value) {
        const sessionId = store.sessionId;
        loadPlan();
        if (next?.mode === 'CHAT' && next.plan && next.planVersion > (previous?.planVersion ?? 0)) {
            await nextTick();
            if (sessionId === store.sessionId && notebook.value === next && planDetails.value) {
                planDetails.value.open = true;
            }
        }
    } else if (outdated.value) {
        notice.value = '计划已更新。当前修改仍在表单中，读取最新计划会替换这些修改。';
    }
});

async function submit(action, extra = {}) {
    const sessionId = store.sessionId;
    busy.value = true;
    notice.value = '';
    try {
        const result = await action({ sessionId, planVersion: baseVersion.value, ...extra });
        if (sessionId === store.sessionId) {
            store.applyWritingNotebook(result);
            loadPlan();
        }
    } catch (error) {
        if (sessionId === store.sessionId) {
            await store.refreshWritingNotebook(sessionId);
            if (sessionId === store.sessionId) notice.value = error?.message || '操作失败，请重试';
        }
    } finally {
        busy.value = false;
    }
}

async function generate() {
    const sessionId = store.sessionId;
    generating.value = true;
    try {
        await submit(generateAgentWritingPlan, { modelSelection: useAgentModelsStore().requestSelection });
        await nextTick();
        if (sessionId === store.sessionId && planDetails.value) planDetails.value.open = true;
    } finally {
        if (sessionId === store.sessionId) generating.value = false;
    }
}

function save() {
    const { goal, audience } = form.value;
    const plan = { goal, audience };
    for (const { key } of listFields) {
        plan[key] = form.value[key].split('\n').map(item => item.trim()).filter(Boolean);
    }
    return submit(saveAgentWritingPlan, { plan });
}

function confirm() {
    return submit(confirmAgentWritingPlan);
}
</script>

<style scoped>
.writing-plan {
    margin: 0 1.25rem 0.5rem;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.625rem;
}
summary { cursor: pointer; padding: 0.65rem 0.9rem; }
summary span { margin-inline-start: 0.5rem; color: var(--text-secondary, #636872); font-size: 0.85rem; }
.plan-body { max-height: min(42vh, 22rem); overflow: auto; padding: 0 0.9rem 0.8rem; }
.plan-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 16rem), 1fr)); gap: 0.65rem; }
label { display: grid; gap: 0.3rem; font-size: 0.85rem; }
input, textarea {
    width: 100%;
    box-sizing: border-box;
    border: 1px solid var(--border-color, #d9dce0);
    border-radius: 0.375rem;
    background: transparent;
    color: inherit;
    padding: 0.4rem;
    font: inherit;
}
textarea { resize: vertical; }
.plan-actions { display: flex; flex-wrap: wrap; gap: 0.5rem; padding-top: 0.65rem; }
.composer-plan-action {
    display: inline-flex;
    min-height: 32px;
    align-items: center;
    gap: 5px;
    color: var(--text-color-secondary);
    white-space: nowrap;
}

@media (max-width: 540px) {
    .composer-plan-label { display: none; }
}
</style>
