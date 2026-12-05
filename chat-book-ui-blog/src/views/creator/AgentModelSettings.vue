<template>
    <main class="model-settings">
        <RouterLink :to="{ name: 'AgentStudio' }">返回 Agent 工作台</RouterLink>
        <h1>模型设置</h1>
        <label>厂商
            <select v-model="providerId" :disabled="store.loadingProviders">
                <option v-for="provider in store.providers" :key="provider.id" :value="provider.id">{{ provider.label }}</option>
            </select>
        </label>
        <p v-if="provider && !provider.configured">服务端尚未配置该厂商的 API Key。</p>
        <p v-if="store.loadingCatalogs[providerId]" role="status">正在读取模型目录…</p>
        <p v-else-if="source" class="source">{{ sourceLabel }}</p>
        <p v-if="store.catalogError" role="status">{{ store.catalogError }}</p>
        <ul v-if="models.length" class="settings-models">
            <li v-for="model in models" :key="model.id">
                <div><strong>{{ model.label }}</strong><small v-if="model.label !== model.id">{{ model.id }}</small></div>
                <div class="row-actions">
                    <UiButton v-if="model.manual" size="small" @click="store.removeManualModel(providerId, model.id)">移除</UiButton>
                    <UiButton size="small" :disabled="!provider?.configured || isSelected(model.id)" @click="store.select(providerId, model.id)">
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
    </main>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import { useAgentModelsStore } from '@/store/agentModels.js';

const store = useAgentModelsStore();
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

onMounted(async () => {
    const providers = await store.ensureProviders(true);
    const savedProvider = store.selection?.providerId;
    providerId.value = providers.some(item => item.id === savedProvider)
        ? savedProvider : store.defaultProviderId || providers[0]?.id || '';
});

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
.model-settings { max-width: 44rem; margin: 0 auto; padding: 2rem 1rem 4rem; width: 100%; box-sizing: border-box; }
h1 { margin: .8rem 0 1.25rem; }
label { display: grid; gap: .35rem; }
select, input {
    color: inherit; background: var(--bg-color-white, white); font: inherit;
    border: 1px solid var(--border-color, #d9dfe1); border-radius: .45rem; padding: .45rem .6rem; min-width: 0;
}
select { max-width: 18rem; }
.settings-models { list-style: none; padding: 0; margin-block: 1rem; border-top: 1px solid var(--border-color, #d9dfe1); }
li { display: flex; justify-content: space-between; align-items: center; gap: 1rem; padding: .75rem 0; border-bottom: 1px solid var(--border-color, #d9dfe1); }
li div { min-width: 0; overflow-wrap: anywhere; }
li small { display: block; margin-block-start: .2rem; }
.row-actions, form { display: flex; gap: .5rem; align-items: end; }
form label { flex: 1; }
.source, small { color: var(--text-secondary, #65717a); }
</style>
