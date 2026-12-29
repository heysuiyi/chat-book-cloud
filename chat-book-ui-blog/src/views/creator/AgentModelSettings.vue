<template>
    <div class="model-settings">
        <RouterLink class="return-link" :to="studioReturn?.path || { name: 'AgentStudio', params: { sessionId } }">
            <ArrowLeft aria-hidden="true" />返回 AI 共创
        </RouterLink>
        <h1>模型设置</h1>
        <label>厂商
            <select v-model="providerId" :disabled="store.loadingProviders || !store.providers.length">
                <option v-for="provider in store.providers" :key="provider.id" :value="provider.id">{{ provider.label }}</option>
            </select>
        </label>
        <p v-if="store.loadingProviders" role="status">正在读取厂商…</p>
        <p v-else-if="!provider && !store.catalogError" role="status">暂无可用厂商</p>
        <p v-else-if="provider && !provider.configured">服务端尚未配置该厂商的 API Key。</p>
        <p v-if="store.loadingCatalogs[providerId]" role="status">正在读取模型目录…</p>
        <p v-else-if="source" class="source">{{ sourceLabel }}</p>
        <p v-if="store.catalogError" role="alert">{{ store.catalogError }}
            <UiButton size="small" text @click="reload">重试</UiButton>
        </p>
        <ul v-if="models.length" class="settings-models">
            <li v-for="model in models" :key="model.id">
                <div><strong>{{ model.label }}</strong><small v-if="model.label !== model.id">{{ model.id }}</small></div>
                <div class="row-actions">
                    <UiButton v-if="model.manual" size="small" @click="store.removeManualModel(providerId, model.id)">移除</UiButton>
                    <UiButton size="small" :class="{ selected: isSelected(model.id) }"
                        :disabled="!provider?.configured || isSelected(model.id)" @click="store.select(providerId, model.id)">
                        {{ isSelected(model.id) ? '当前模型' : '使用' }}
                    </UiButton>
                </div>
            </li>
        </ul>
        <p v-if="store.managedDirectory">模型由管理员发布。手工模型 ID 需由管理员登记。</p>
        <form v-else-if="provider" @submit.prevent="save">
            <label>手动添加模型 ID <input v-model="manual" type="text" autocomplete="off" maxlength="128" required></label>
            <UiButton size="small" native-type="submit" type="primary">添加</UiButton>
        </form>
        <p v-if="manualError" role="status">{{ manualError }}</p>
    </div>
</template>

<script setup>
import { computed, inject, onMounted, ref, watch } from 'vue';
import { ArrowLeft } from '@/components/ui/icons.js';
import UiButton from '@/components/ui/UiButton.vue';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
const studioReturn = inject('studioReturn', null);
defineProps({ sessionId: { type: String, default: '' } });
const providerId = ref('');
const manual = ref('');
const manualError = ref('');
const provider = computed(() => store.providers.find(item => item.id === providerId.value));
const models = computed(() => providerId.value ? store.modelsFor(providerId.value) : []);
const source = computed(() => store.catalogs[providerId.value]?.source);
const sourceLabel = computed(() => ({
    dynamic: '来自厂商目录', preset: '预置模型目录', fallback: '厂商目录暂不可用，当前显示预置模型',
    managed: '管理员已发布的模型'
})[source.value]);

async function reload() {
    if (provider.value) return store.loadCatalog(providerId.value, true);
    const providers = await store.ensureProviders(true);
    const savedProvider = store.selection?.providerId;
    providerId.value = providers.some(item => item.id === savedProvider)
        ? savedProvider : store.defaultProviderId || providers[0]?.id || '';
}
onMounted(reload);

watch(providerId, id => {
    manual.value = '';
    manualError.value = '';
    if (id) store.loadCatalog(id, true);
});

function isSelected(modelId) {
    const selected = store.selection;
    return selected?.providerId === providerId.value && selected.modelId === modelId;
}

function save() {
    if (!store.addManualModel(providerId.value, manual.value)) {
        manualError.value = '请输入有效的模型 ID';
        return;
    }
    manual.value = '';
    manualError.value = '';
}
</script>

<style scoped>
.model-settings {
    width: 100%; max-width: 44rem; margin: 0 auto; padding: clamp(20px, 4vw, 48px) 1rem 4rem;
    color: var(--text-color-primary); font-size: var(--font-size-base);
}
.return-link { display: flex; align-items: center; gap: 6px; width: fit-content; color: var(--color-primary-active); }
.return-link svg { width: 16px; height: 16px; }
h1 { margin: 1.25rem 0; font-size: 24px; }
label { display: grid; gap: .5rem; }
select, input {
    color: inherit; background: var(--bg-color-white); font: inherit;
    border: 1px solid var(--border-color-base); border-radius: var(--border-radius-base); padding: .55rem .7rem; min-width: 0;
}
select { max-width: 18rem; }
.settings-models { list-style: none; padding: 0; margin-block: 1rem; background: var(--bg-color-white);
    border: 1px solid var(--border-color-base); border-radius: var(--border-radius-large); }
li { display: flex; justify-content: space-between; align-items: center; gap: 1rem; padding: 1rem; }
li + li { border-top: 1px solid var(--border-color-base); }
li div { min-width: 0; overflow-wrap: anywhere; }
li small { display: block; margin-block-start: .2rem; }
.row-actions, form { display: flex; gap: .5rem; align-items: end; }
.row-actions { flex: none; }
.row-actions .selected { background: var(--color-primary-light); color: var(--color-primary-active); border-color: transparent; }
form label { flex: 1; }
p, small { color: var(--text-color-secondary); font-size: 13px; }
[role=alert] { color: var(--color-danger); }
</style>
