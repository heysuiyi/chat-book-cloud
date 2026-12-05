<template>
    <UiButton text size="small" aria-haspopup="dialog" :disabled="disabled || pending" @click="open = true">
        确认首稿
    </UiButton>
    <UiOverlay v-if="open" :model-value="open" title="按大纲生成首稿" width="28rem"
        :close-on-click-modal="false" @update:model-value="close">
        <p>{{ store.writingNotebook?.plan?.goal }} · v{{ proposal.planVersion }}</p>
        <p v-if="store.writingNotebook?.mode === 'CHAT'">确认后将以该版本为首稿依据。</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <template #footer>
            <UiButton :disabled="pending" @click="close">取消</UiButton>
            <UiButton type="primary" :loading="pending" :disabled="disabled || pending" @click="confirm">
                确认并生成
            </UiButton>
        </template>
    </UiOverlay>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { confirmAgentWritingPlan } from '@/views/creator/_domain/agent.js';

const props = defineProps({ proposal: { type: Object, required: true }, disabled: Boolean });
const store = useAgentStudioStore();
const open = ref(false);
const pending = ref(false);
const error = ref('');
let active = true;
onBeforeUnmount(() => { active = false; });

function close() {
    if (pending.value) return;
    error.value = '';
    open.value = false;
}

function isCurrent(target) {
    return active && props.proposal === target && store.sessionId === target.sessionId
        && store.writingNotebook?.planVersion === target.planVersion && !store.draft?.draftId;
}

async function confirm() {
    const target = props.proposal;
    if (props.disabled || pending.value || !isCurrent(target)) return;
    pending.value = true;
    error.value = '';
    try {
        if (store.writingNotebook.mode === 'CHAT') {
            const confirmed = await confirmAgentWritingPlan({
                sessionId: target.sessionId, planVersion: target.planVersion
            });
            if (!isCurrent(target)) return;
            if (confirmed?.mode !== 'WRITING' || confirmed.planVersion !== target.planVersion) {
                throw new Error('写作计划已有更新，请重新发起首稿请求。');
            }
            store.applyWritingNotebook(confirmed);
        }
        if (isCurrent(target) && store.writingNotebook.mode === 'WRITING') {
            open.value = false;
            await store.createDraftFromSession();
        }
    } catch (cause) {
        if (isCurrent(target)) error.value = cause?.message || '确认失败，请重试。';
    } finally {
        pending.value = false;
    }
}
</script>
