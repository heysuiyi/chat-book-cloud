<template>
    <UiOverlay :model-value="true" title="移动对话" width="400px" :dismissible="!busy"
        @update:model-value="emit('close')">
        <p class="subject">{{ session.title }}</p>
        <div class="destinations">
            <button v-if="session.workspaceId" type="button" :disabled="busy" @click="move(null)">
                <MessageCircle aria-hidden="true" />移出工作区，放回最近对话
            </button>
            <button v-for="space in spaces" :key="space.id" type="button"
                :disabled="busy || session.workspaceId === space.id" @click="move(space.id)">
                <Folder aria-hidden="true" />{{ space.title }}
                <small v-if="session.workspaceId === space.id">当前</small>
            </button>
            <p v-if="loading" role="status">正在加载…</p>
            <p v-else-if="!spaces.length && !error">还没有工作区，请先在侧栏新建。</p>
            <UiButton v-else-if="spaces.length < total" text :disabled="busy" @click="load">更多工作区</UiButton>
        </div>
        <p v-if="error" role="alert">{{ error }}</p>
    </UiOverlay>
</template>

<script setup>
import { onMounted, ref } from 'vue';
import { Folder, MessageCircle } from '@/components/ui/icons.js';
import UiButton from '@/components/ui/UiButton.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { getAgentWorkspaces } from '../../_domain/agent.js';

const props = defineProps({ session: { type: Object, required: true } });
const emit = defineEmits(['close']);
const store = useAgentStudioStore();
const spaces = ref([]);
const total = ref(0);
const loading = ref(false);
const busy = ref(false);
const error = ref('');
let page = 0;

async function load() {
    if (loading.value) return;
    loading.value = true;
    error.value = '';
    try {
        const data = await getAgentWorkspaces(page + 1, 24, '');
        spaces.value.push(...data.list);
        total.value = data.total;
        page++;
    } catch {
        error.value = '读取工作区失败，请重新打开。';
    } finally {
        loading.value = false;
    }
}

async function move(id) {
    if (busy.value) return;
    busy.value = true;
    try {
        await store.moveSession(props.session, id);
        emit('close');
    } catch {
        error.value = '移动失败，请稍后重试。';
    } finally {
        busy.value = false;
    }
}
onMounted(load);
</script>

<style scoped>
.subject { margin: 0 0 12px; color: var(--text-color-secondary); overflow-wrap: anywhere; }
.destinations { max-height: 55dvh; overflow: auto; }
.destinations > button { display: flex; align-items: center; text-align: start; gap: 10px; padding: 10px;
    border: 0; background: transparent; color: inherit; border-radius: 8px; width: 100%; font: inherit;
    cursor: pointer; overflow-wrap: anywhere; }
.destinations > button:hover { background: var(--bg-color-base); }
.destinations > button:disabled { opacity: .6; cursor: default; }
.destinations svg { width: 17px; height: 17px; flex: none; }
small { margin-inline-start: auto; flex: none; }
[role="alert"] { color: var(--color-danger); }
</style>
