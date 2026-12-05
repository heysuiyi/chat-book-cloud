import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import { getAgentModelProviders, getAgentModels } from '@/views/creator/_domain/agent.js';

const KEY = 'chat-book.agent-models.v1';
const VALID_ID = /^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/;

function readPreference() {
    try {
        return JSON.parse(localStorage.getItem(KEY) || '{}') || {};
    } catch {
        return {};
    }
}

/** 厂商目录由服务端获取。浏览器仅保存模型 ID、手动目录和思考档位。 */
export const useAgentModelsStore = defineStore('agentModels', () => {
    const saved = readPreference();
    const providers = ref([]);
    const defaultProviderId = ref(null);
    const managedDirectory = ref(null);
    const catalogs = ref({});
    const catalogError = ref('');
    const manualModels = ref(saved.manualModels && typeof saved.manualModels === 'object' ? saved.manualModels : {});
    const selection = ref(saved.mode === 'AUTO' ? null : saved.selection || null);
    const canSelectAuto = computed(() => managedDirectory.value !== false);
    const auto = computed(() => !selection.value && canSelectAuto.value);
    const effort = ref(typeof saved.effort === 'string' ? saved.effort : '');
    const loadingProviders = ref(false);
    const loadingCatalogs = ref({});
    let providerRequest;
    const catalogRequests = new Map();

    function persist() {
        try {
            localStorage.setItem(KEY, JSON.stringify({
                manualModels: manualModels.value, selection: selection.value, effort: effort.value,
                ...(auto.value ? { mode: 'AUTO' } : {})
            }));
        } catch {
            // Preferences remain available in the current session.
        }
    }

    function ensureProviders(refresh = false) {
        if (providerRequest) return providerRequest;
        if (!refresh && providers.value.length) return Promise.resolve(providers.value);
        loadingProviders.value = true;
        providerRequest = getAgentModelProviders().then(data => {
            providers.value = data.providers;
            defaultProviderId.value = data.defaultProviderId;
            managedDirectory.value = data.managed === true;
            catalogError.value = '';
            return providers.value;
        }).catch(error => {
            catalogError.value = error?.message || '读取模型厂商失败';
            return [];
        }).finally(() => {
            loadingProviders.value = false;
            providerRequest = null;
        });
        return providerRequest;
    }

    function loadCatalog(providerId, refresh = false) {
        if (catalogRequests.has(providerId)) return catalogRequests.get(providerId);
        if (!refresh && catalogs.value[providerId]) return Promise.resolve(catalogs.value[providerId]);
        loadingCatalogs.value[providerId] = true;
        const pending = getAgentModels(providerId).then(data => {
            catalogs.value[providerId] = data;
            catalogError.value = '';
            return data;
        }).catch(error => {
            catalogError.value = error?.message || '读取模型目录失败';
            return null;
        }).finally(() => {
            delete loadingCatalogs.value[providerId];
            catalogRequests.delete(providerId);
        });
        catalogRequests.set(providerId, pending);
        return pending;
    }

    async function loadSelectableCatalogs() {
        const available = await ensureProviders(true);
        await Promise.all(available.map(item => loadCatalog(item.id, managedDirectory.value)));
    }

    function modelsFor(providerId) {
        const provider = providers.value.find(item => item.id === providerId);
        const models = new Map();
        if (provider?.defaultModel) models.set(provider.defaultModel.id, provider.defaultModel);
        for (const model of (catalogs.value[providerId]?.models || [])) models.set(model.id, model);
        if (managedDirectory.value) return [...models.values()];
        for (const id of (manualModels.value[providerId] || [])) {
            if (!models.has(id)) models.set(id, { id, label: id, efforts: [], manual: true });
        }
        return [...models.values()];
    }

    const activeProvider = computed(() => auto.value ? undefined
        : providers.value.find(item => item.id === (selection.value?.providerId || defaultProviderId.value)));
    const activeModel = computed(() => {
        const provider = activeProvider.value;
        if (!provider) return selection.value ? { id: selection.value.modelId, label: selection.value.modelId, efforts: [] } : null;
        if (!selection.value?.modelId) return modelsFor(provider.id).find(model => model.id === provider.defaultModel?.id);
        return modelsFor(provider.id).find(model => model.id === selection.value.modelId)
            || { id: selection.value.modelId, label: selection.value.modelId, efforts: [] };
    });
    const supportedEfforts = computed(() => auto.value ? [] : activeModel.value?.efforts || []);
    const activeEffort = computed(() => supportedEfforts.value.includes(effort.value) ? effort.value : '');

    /** 创作请求默认自动分流，固定模型时传厂商、模型和有效思考档位。 */
    const requestSelection = computed(() => {
        if (auto.value) return { mode: 'AUTO' };
        if (selection.value) {
            return { providerId: selection.value.providerId, modelId: selection.value.modelId, effort: activeEffort.value || null };
        }
        if (!activeProvider.value || !activeModel.value || !activeEffort.value) return undefined;
        return {
            providerId: activeProvider.value.id,
            modelId: activeModel.value.id,
            effort: activeEffort.value || null
        };
    });

    function select(providerId, modelId) {
        selection.value = providerId && modelId ? { providerId, modelId } : null;
        effort.value = '';
        persist();
    }

    function selectAuto() {
        if (canSelectAuto.value) select();
    }

    function selectEffort(value) {
        effort.value = supportedEfforts.value.includes(value) ? value : '';
        persist();
    }

    function addManualModel(providerId, value) {
        const id = value.trim();
        if (managedDirectory.value || !VALID_ID.test(id)) return false;
        manualModels.value[providerId] = [...new Set([...(manualModels.value[providerId] || []), id])];
        persist();
        return true;
    }

    function removeManualModel(providerId, modelId) {
        manualModels.value[providerId] = (manualModels.value[providerId] || []).filter(id => id !== modelId);
        if (selection.value?.providerId === providerId && selection.value.modelId === modelId) select();
        persist();
    }

    return { providers, defaultProviderId, managedDirectory, catalogs, catalogError, manualModels, selection, canSelectAuto, auto, activeProvider, activeModel,
        activeEffort, supportedEfforts, requestSelection, loadingProviders, loadingCatalogs, ensureProviders, loadCatalog,
        loadSelectableCatalogs, modelsFor, select, selectAuto, selectEffort, addManualModel, removeManualModel };
});
