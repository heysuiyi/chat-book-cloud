// @vitest-environment jsdom
import { mount, flushPromises, DOMWrapper } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import ModelPicker from './ModelPicker.vue';
import AgentModelSettings from '@/views/creator/AgentModelSettings.vue';
import { useAgentModelsStore } from '@/store/agentModels.js';

const api = vi.hoisted(() => ({ providers: vi.fn(), models: vi.fn() }));
vi.mock('@/views/creator/_domain/agent.js', () => ({
    getAgentModelProviders: api.providers, getAgentModels: api.models
}));

const model = { id: 'deepseek-flash', label: 'DeepSeek Flash', efforts: ['low', 'high', 'max'] };
const alternate = { id: 'gpt-5.4', label: 'GPT 5.4', efforts: ['low', 'medium', 'high'] };

describe('Agent model and thinking control', () => {
    beforeEach(() => {
        localStorage.clear();
        vi.clearAllMocks();
        api.providers.mockResolvedValue({ defaultProviderId: 'deepseek', providers: [
            { id: 'deepseek', label: 'DeepSeek', configured: true, defaultModel: model },
            { id: 'openai', label: 'OpenAI', configured: true, defaultModel: alternate }
        ] });
        api.models.mockImplementation(id => Promise.resolve({ source: 'dynamic', models: [id === 'openai' ? alternate : model] }));
    });

    it('adjusts effort with the slider and returns to it after choosing a model', async () => {
        const pinia = createPinia();
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: { Teleport: true } } });
        const store = useAgentModelsStore(pinia);
        store.select('deepseek', 'deepseek-flash');

        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(picker.find('input[type="search"]').exists()).toBe(false);
        await picker.get('input[type="range"]').setValue('1');
        expect(store.requestSelection.effort).toBe('low');

        await picker.get('.model-heading').trigger('click');
        await flushPromises();
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('选择模型');
        const options = picker.findAll('.model-item');
        expect(options.map(item => item.text())).toEqual(['DeepSeek Flash', 'GPT 5.4']);
        await options[1].trigger('click');

        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(picker.get('.model-heading').text()).toContain('GPT 5.4');
        expect(store.requestSelection).toEqual({ providerId: 'openai', modelId: 'gpt-5.4', effort: null });
        await picker.get('input[type="range"]').setValue('2');
        expect(store.requestSelection.effort).toBe('medium');
        expect(picker.get('input[type="range"]').attributes('aria-valuetext')).toBe('中');

        await picker.get('.model-heading').trigger('click');
        await picker.get('[role="dialog"]').trigger('keydown', { key: 'Escape' });
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(store.requestSelection.effort).toBe('medium');

        await picker.trigger('keydown', { key: 'Escape' });
        expect(picker.find('[role="dialog"]').exists()).toBe(false);
        expect(picker.get('.model-trigger').text()).toContain('GPT 5.4');
    });

    it('displays a readable Claude name while retaining the provider model ID', async () => {
        const claude = { id: 'claude-sonnet-4-6', label: 'claude-sonnet-4-6', efforts: ['low'] };
        api.providers.mockResolvedValue({ defaultProviderId: 'anthropic', providers: [
            { id: 'anthropic', label: 'Anthropic', configured: true, defaultModel: claude }
        ] });
        api.models.mockResolvedValue({ source: 'preset', models: [claude] });

        const pinia = createPinia();
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: { Teleport: true, RouterLink: true } } });
        await useAgentModelsStore(pinia).ensureProviders();
        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        expect(picker.get('.model-trigger-label').text()).toBe('Claude Sonnet 4.6');
        expect(picker.get('.model-heading').text()).toContain('Claude Sonnet 4.6');
        expect(picker.get('.model-trigger-effort').text()).toBe('默认');
        await picker.get('input[type="range"]').setValue('1');
        expect(picker.get('.model-trigger-effort').text()).toBe('低');
        expect(useAgentModelsStore(pinia).requestSelection.modelId).toBe('claude-sonnet-4-6');
    });

    it('loads the vendor catalog on the settings page and persists a manually entered model', async () => {
        const pinia = createPinia();
        const settings = mount(AgentModelSettings, { global: { plugins: [pinia], stubs: ['RouterLink'] } });
        await flushPromises();

        expect(api.models).toHaveBeenCalledWith('deepseek');
        await settings.get('select').setValue('openai');
        await flushPromises();
        expect(api.models).toHaveBeenCalledWith('openai');
        await settings.get('input').setValue('custom-writing');
        await settings.get('form').trigger('submit');

        expect(settings.text()).toContain('custom-writing');
        expect(useAgentModelsStore(pinia).modelsFor('openai')).toContainEqual({
            id: 'custom-writing', label: 'custom-writing', efforts: [], manual: true
        });
    });

    it('does not replace a selected model with the default after its vendor is taken offline', async () => {
        const store = useAgentModelsStore(createPinia());
        store.select('openai', 'custom-writing');
        api.providers.mockResolvedValue({ defaultProviderId: 'deepseek', managed: true, providers: [] });
        await store.ensureProviders(true);

        expect(store.requestSelection).toEqual({ providerId: 'openai', modelId: 'custom-writing', effort: null });
        expect(store.addManualModel('deepseek', 'unpublished-model')).toBe(false);
    });

    it('defaults to Auto with a flat picker and keeps a saved fixed model across reloads', async () => {
        const store = useAgentModelsStore(createPinia());
        expect(store.requestSelection).toEqual({ mode: 'AUTO' });
        const directory = await api.providers();
        api.providers.mockResolvedValue({ ...directory, managed: true });
        const pinia = createPinia();
        const picker = mount(ModelPicker, {
            attachTo: document.body,
            global: { plugins: [pinia] }
        });
        const dialog = () => new DOMWrapper(document.querySelector('.model-popover'));
        const preferences = useAgentModelsStore(pinia);
        expect(picker.get('.model-trigger-label').text()).toBe('自动选择');
        await picker.get('.model-trigger').trigger('click');
        await dialog().get('.model-heading').trigger('click');
        await flushPromises();

        const options = dialog().findAll('.model-item');
        expect(options.map(item => item.text())).toEqual(['自动选择', 'DeepSeek Flash', 'GPT 5.4']);
        expect(options[0].attributes('aria-pressed')).toBe('true');
        expect(dialog().find('input[type="search"]').exists()).toBe(false);
        expect(dialog().text()).not.toContain('服务端默认');
        expect(dialog().find('.provider-label').exists()).toBe(false);
        expect(document.activeElement).toBe(dialog().get('.model-back').element);

        await options[2].trigger('click');
        expect(useAgentModelsStore(createPinia()).requestSelection).toEqual({
            providerId: 'openai', modelId: 'gpt-5.4', effort: null
        });
        await dialog().get('.model-heading').trigger('click');
        await dialog().get('.model-item').trigger('click');
        expect(preferences.requestSelection).toEqual({ mode: 'AUTO' });
        expect(useAgentModelsStore(createPinia()).requestSelection).toEqual({ mode: 'AUTO' });
        picker.unmount();
    });

    it('uses the server fallback with an old directory that lacks Auto support', async () => {
        const store = useAgentModelsStore(createPinia());
        await store.ensureProviders();
        expect(store.canSelectAuto).toBe(false);
        expect(store.requestSelection).toBeUndefined();
    });
});
