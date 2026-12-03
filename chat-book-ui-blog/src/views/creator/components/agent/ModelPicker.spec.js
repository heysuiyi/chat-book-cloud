// @vitest-environment jsdom
import { mount, flushPromises } from '@vue/test-utils';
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

    it('opens thinking first, pushes model list, and pops to the selected model’s thinking panel', async () => {
        const pinia = createPinia();
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: ['RouterLink'] } });
        const store = useAgentModelsStore(pinia);

        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(picker.find('.model-list').exists()).toBe(false);

        await picker.get('input[type="range"]').setValue('2');
        expect(store.requestSelection).toEqual({ providerId: 'deepseek', modelId: 'deepseek-flash', effort: 'high' });

        await picker.get('.model-heading').trigger('click');
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('选择模型');
        await picker.findAll('.model-item').find(item => item.text() === 'GPT 5.4').trigger('click');
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(picker.get('.model-heading').text()).toContain('GPT 5.4');
        expect(store.requestSelection).toEqual({ providerId: 'openai', modelId: 'gpt-5.4', effort: null });

        await picker.trigger('keydown', { key: 'Escape' });
        expect(picker.find('[role="dialog"]').exists()).toBe(false);
    });

    it('displays a readable Claude name while retaining the provider model ID', async () => {
        const claude = { id: 'claude-sonnet-4-6', label: 'claude-sonnet-4-6', efforts: ['low'] };
        api.providers.mockResolvedValue({ defaultProviderId: 'anthropic', providers: [
            { id: 'anthropic', label: 'Anthropic', configured: true, defaultModel: claude }
        ] });
        api.models.mockResolvedValue({ source: 'preset', models: [claude] });

        const pinia = createPinia();
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: ['RouterLink'] } });
        await useAgentModelsStore(pinia).ensureProviders();
        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        expect(picker.get('.model-trigger-label').text()).toBe('选择模型');
        expect(picker.get('.model-heading').text()).toContain('Claude Sonnet 4.6');
        expect(picker.get('.model-heading-effort').text()).toBe('默认');
        await picker.get('input[type="range"]').setValue('1');
        expect(picker.get('.model-heading-effort').text()).toBe('低');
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
});
