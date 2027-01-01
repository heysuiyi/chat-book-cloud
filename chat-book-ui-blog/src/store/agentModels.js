import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import { getAgentModelProviders, getAgentModels } from '@/views/creator/_domain/agent.js';

const KEY = 'chat-book.agent-models.v1';
const VALID_ID = /^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/;
const EFFORT_ALIASES = {
    none: ['none'],
    low: ['low', 'minimal'],
    medium: ['medium'],
    high: ['high', 'xhigh', 'max']
};
const AUTO_EFFORTS = ['low', 'medium', 'high'];

export function displayModelName(model) {
    const label = model?.label || model?.id || '模型';
    const claude = /^claude-(sonnet|opus|haiku)-(\d+)-(\d+)$/.exec(label);
    if (!claude) return label;

    const [, family, major, minor] = claude;
    return `Claude ${family[0].toUpperCase()}${family.slice(1)} ${major}.${minor}`;
}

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
    const effort = ref(saved.effort === 'default' ? 'default'
        : Object.keys(EFFORT_ALIASES).find(level => EFFORT_ALIASES[level].includes(saved.effort)) || 'medium');
    // Keep the local model's budget choice separate from shared provider preferences.
    const miniCpmEffort = ref(saved.miniCpmEffort);
    const loadingProviders = ref(false);
    const loadingCatalogs = ref({});
    let providerRequest;
    const catalogRequests = new Map();

    function persist() {
        try {
            localStorage.setItem(KEY, JSON.stringify({
                manualModels: manualModels.value, selection: selection.value, effort: effort.value,
                ...(miniCpmEffort.value ? { miniCpmEffort: miniCpmEffort.value } : {}),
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

    function isPublishedCatalog(catalog) {
        return managedDirectory.value && Array.isArray(catalog?.models) && catalog.source !== 'fallback';
    }

    function loadCatalog(providerId, refresh = false) {
        if (catalogRequests.has(providerId)) return catalogRequests.get(providerId);
        if (!refresh && catalogs.value[providerId]) return Promise.resolve(catalogs.value[providerId]);
        loadingCatalogs.value[providerId] = true;
        const pending = getAgentModels(providerId).then(data => {
            catalogs.value[providerId] = data;
            catalogError.value = '';
            // 厂商列表只包含默认模型，等对应的已发布目录返回后才能判断固定选择是否失效。
            if (selection.value?.providerId === providerId && isPublishedCatalog(data)
                && !data.models.some(model => model.id === selection.value.modelId)) {
                selectAuto();
            }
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

    async function ensureActiveCatalog(refresh = false) {
        await ensureProviders(refresh);
        const providerId = activeProvider.value?.id;
        if (providerId) await loadCatalog(providerId, refresh && managedDirectory.value);
    }

    async function loadSelectableCatalogs() {
        const available = await ensureProviders(true);
        await Promise.all(available.map(item => loadCatalog(item.id, managedDirectory.value)));
    }

    function modelsFor(providerId) {
        const catalog = catalogs.value[providerId];
        const defaultModel = providers.value.find(item => item.id === providerId)?.defaultModel;
        const models = new Map();
        if (defaultModel && (!isPublishedCatalog(catalog) || catalog.models.some(model => model.id === defaultModel.id))) {
            models.set(defaultModel.id, defaultModel);
        }
        for (const model of (catalog?.models || [])) models.set(model.id, model);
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
        const id = selection.value?.modelId || provider?.defaultModel?.id;
        if (!id) return null;
        const model = provider && modelsFor(provider.id).find(item => item.id === id);
        return model || (managedDirectory.value === false ? { id, label: id, efforts: [] } : null);
    });
    const modelEfforts = computed(() => activeModel.value?.efforts || []);
    const effortForRequest = computed(() => {
        const supported = modelEfforts.value;
        const mapped = Object.fromEntries(Object.entries(EFFORT_ALIASES)
            .map(([level, aliases]) => [level, aliases.find(alias => supported.includes(alias)) || null]));
        const higherEffort = ['xhigh', 'max'].find(level => supported.includes(level));
        if (mapped.low && !mapped.medium && mapped.high === 'high' && higherEffort) {
            mapped.medium = mapped.high;
            mapped.high = higherEffort;
        }
        return mapped;
    });
    const supportedEfforts = computed(() => {
        if (auto.value) return AUTO_EFFORTS;
        const levels = Object.keys(EFFORT_ALIASES).filter(level => effortForRequest.value[level]);
        // A single optional setting needs a way back to the provider default.
        if (levels.length === 1) levels.unshift('default');
        return levels;
    });
    const usesMiniCpmBudget = computed(() => !auto.value && activeProvider.value?.id === 'openai'
        && activeModel.value?.id === 'minicpm5-15b-a2.5b' && modelEfforts.value.includes('low'));
    const defaultEffort = computed(() => {
        if (usesMiniCpmBudget.value) return 'low';
        const levels = supportedEfforts.value;
        return levels.includes('medium') ? 'medium' : levels[0];
    });
    const activeEffort = computed(() => {
        const preferred = usesMiniCpmBudget.value ? miniCpmEffort.value : effort.value;
        return supportedEfforts.value.includes(preferred) ? preferred : defaultEffort.value;
    });

    /** 创作请求默认自动分流，固定模型时传厂商、模型和有效思考档位。 */
    const requestSelection = computed(() => {
        if (auto.value) return { mode: 'AUTO', effort: activeEffort.value };
        const requestedEffort = effortForRequest.value[activeEffort.value] ?? null;
        if (selection.value) {
            return { providerId: selection.value.providerId, modelId: selection.value.modelId, effort: requestedEffort };
        }
        if (!activeProvider.value || !activeModel.value || !requestedEffort) return undefined;
        return {
            providerId: activeProvider.value.id,
            modelId: activeModel.value.id,
            effort: requestedEffort
        };
    });

    function select(providerId, modelId) {
        selection.value = providerId && modelId ? { providerId, modelId } : null;
        persist();
    }

    function selectAuto() {
        if (canSelectAuto.value) select();
    }

    function selectEffort(value) {
        if (!supportedEfforts.value.includes(value)) return;
        if (usesMiniCpmBudget.value) miniCpmEffort.value = value;
        else effort.value = value;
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
        activeEffort, defaultEffort, supportedEfforts, requestSelection, loadingProviders, loadingCatalogs, ensureProviders, loadCatalog,
        ensureActiveCatalog, loadSelectableCatalogs, modelsFor, select, selectAuto, selectEffort, addManualModel, removeManualModel };
});
