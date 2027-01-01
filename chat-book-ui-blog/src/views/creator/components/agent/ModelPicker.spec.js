// @vitest-environment jsdom
import { mount, flushPromises, DOMWrapper } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { nextTick } from 'vue';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import ModelPicker from './ModelPicker.vue';
import AgentModelSettings from '@/views/creator/AgentModelSettings.vue';
import { useAgentModelsStore } from '@/store/agentModels.js';

const api = vi.hoisted(() => ({ providers: vi.fn(), models: vi.fn() }));
vi.mock('@/views/creator/_domain/agent.js', () => ({
    getAgentModelProviders: api.providers, getAgentModels: api.models
}));

const model = { id: 'deepseek-flash', label: 'DeepSeek Flash', efforts: ['none', 'low', 'high', 'max'] };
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

    it('maps the displayed levels to vendor values and keeps compatible preferences across models', async () => {
        const pinia = createPinia();
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: { Teleport: true } } });
        const store = useAgentModelsStore(pinia);
        store.select('deepseek', 'deepseek-flash');

        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(picker.find('input[type="search"]').exists()).toBe(false);
        const slider = () => picker.get('input[type="range"]');
        expect(slider().attributes('aria-valuetext')).toBe('中等');
        await slider().setValue('0');
        expect(slider().attributes('aria-valuetext')).toBe('关闭');
        expect(store.requestSelection.effort).toBe('none');
        expect(slider().attributes('max')).toBe('3');
        expect(picker.findAll('.effort-ticks span')).toHaveLength(4);
        await slider().setValue('2');
        expect(slider().attributes('aria-valuetext')).toBe('中等');
        expect(store.requestSelection.effort).toBe('high');
        await slider().setValue('3');
        expect(slider().attributes('aria-valuetext')).toBe('高');
        expect(store.requestSelection.effort).toBe('max');
        await slider().setValue('1');
        expect(slider().attributes('aria-valuetext')).toBe('普通');
        expect(store.requestSelection.effort).toBe('low');

        await picker.get('.model-heading').trigger('click');
        await flushPromises();
        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('选择模型');
        const options = picker.findAll('.model-item');
        expect(options.map(item => item.text())).toEqual(['DeepSeek Flash', 'GPT 5.4']);
        await options[1].trigger('click');

        expect(picker.get('[role="dialog"]').attributes('aria-label')).toBe('思考强度');
        expect(picker.get('.model-heading').text()).toContain('GPT 5.4');
        expect(store.requestSelection).toEqual({ providerId: 'openai', modelId: 'gpt-5.4', effort: 'low' });
        expect(slider().attributes('aria-valuetext')).toBe('普通');
        expect(slider().attributes('max')).toBe('2');
        await slider().setValue('1');
        expect(store.requestSelection.effort).toBe('medium');
        expect(slider().attributes('aria-valuetext')).toBe('中等');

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
        expect(useAgentModelsStore(pinia).requestSelection).toBeUndefined();
        await picker.get('input[type="range"]').setValue('1');
        expect(picker.get('.model-trigger-effort').text()).toBe('普通');
        expect(useAgentModelsStore(pinia).requestSelection.modelId).toBe('claude-sonnet-4-6');
    });

    it('defaults only local MiniCPM5 15B to 普通 and remembers its independent effort', async () => {
        const mini = { id: 'minicpm5-15b-a2.5b', label: 'MiniCPM5-15B-A2.5B', efforts: ['none', 'low', 'high'] };
        const other = { ...mini, id: 'other', label: 'Other' };
        api.models.mockResolvedValue({ source: 'dynamic', models: [alternate, mini, other] });
        const pinia = createPinia();
        const store = useAgentModelsStore(pinia);
        await store.ensureProviders();
        await store.loadCatalog('openai');
        store.select('openai', other.id);
        expect(store.defaultEffort).toBe('none');
        store.select('openai', alternate.id);
        store.selectEffort('high');
        store.select('openai', mini.id);
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: { Teleport: true } } });
        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        const slider = () => picker.get('input[type="range"]');
        expect(store.supportedEfforts).toEqual(['none', 'low', 'high']);
        expect(slider().attributes('aria-valuetext')).toBe('普通');
        expect(store.requestSelection.effort).toBe('low');
        await slider().setValue('2');
        expect(store.requestSelection.effort).toBe('high');
        await picker.get('[aria-label="重置为普通强度"]').trigger('click');
        expect(store.requestSelection.effort).toBe('low');
        await slider().setValue('0');
        expect(store.requestSelection.effort).toBe('none');
        const restored = useAgentModelsStore(createPinia());
        await restored.ensureProviders();
        await restored.loadCatalog('openai');
        expect(restored.requestSelection.effort).toBe('none');
        restored.select('openai', alternate.id);
        expect(restored.requestSelection.effort).toBe('high');
        expect(restored.defaultEffort).toBe('medium');
        picker.unmount();
    });

    it('tracks between ticks while dragging and commits only on release', async () => {
        const pinia = createPinia();
        const store = useAgentModelsStore(pinia);
        store.select('deepseek', model.id);
        const picker = mount(ModelPicker, { attachTo: document.body, global: { plugins: [pinia] } });
        await picker.get('.model-trigger').trigger('click');
        await flushPromises();

        const dialog = new DOMWrapper(document.querySelector('.model-popover'));
        const track = dialog.get('.effort-slider');
        const slider = dialog.get('input[type="range"]');
        await slider.setValue('0');
        slider.element.style.setProperty('--effort-thumb-size', '30px');
        vi.spyOn(slider.element, 'getBoundingClientRect').mockReturnValue({ left: 0, width: 230 });
        slider.element.setPointerCapture = vi.fn();
        const sendPointer = async (type, clientX) => {
            slider.element.dispatchEvent(new PointerEvent(type, {
                clientX, pointerId: 1, isPrimary: true, bubbles: true, cancelable: true
            }));
            await nextTick();
        };

        await sendPointer('pointerdown', 15);
        expect(slider.element.setPointerCapture).toHaveBeenCalledWith(1);
        await sendPointer('pointermove', 115);
        expect(track.classes()).toContain('is-dragging');
        expect(track.element.style.getPropertyValue('--effort-progress')).toBe('0.5');
        expect(store.requestSelection.effort).toBe('none');

        await sendPointer('pointerup', 115);
        expect(track.classes()).not.toContain('is-dragging');
        expect(slider.attributes('aria-valuetext')).toBe('中等');
        expect(store.requestSelection.effort).toBe('high');

        await sendPointer('pointerdown', 148);
        await sendPointer('pointermove', 205);
        expect(picker.get('.model-trigger-effort').text()).toBe('高');
        await sendPointer('pointercancel', 205);
        expect(picker.get('.model-trigger-effort').text()).toBe('中等');
        expect(track.classes()).not.toContain('is-dragging');
        expect(store.requestSelection.effort).toBe('high');
        picker.unmount();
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

    it('clears a fixed model only when its own published catalog confirms removal', async () => {
        const directory = await api.providers();
        api.providers.mockResolvedValue({ ...directory, managed: true });
        const store = useAgentModelsStore(createPinia());
        await store.ensureProviders();
        store.select('openai', 'custom-writing');
        await store.loadCatalog('deepseek');
        api.models.mockRejectedValueOnce(new Error('offline'));
        await store.loadCatalog('openai');
        expect(store.requestSelection.modelId).toBe('custom-writing');
        api.models.mockResolvedValueOnce({ source: 'fallback', models: [alternate] });
        await store.loadCatalog('openai');
        expect(store.requestSelection.modelId).toBe('custom-writing');

        api.models.mockResolvedValueOnce({ source: 'managed', models: [alternate, { id: 'custom-writing', label: '写作' }] });
        await store.loadCatalog('openai', true);
        expect(store.activeModel.label).toBe('写作');
        api.models.mockResolvedValueOnce({ source: 'managed', models: [alternate] });
        await store.loadCatalog('openai', true);
        expect(store.auto).toBe(true);
        expect(useAgentModelsStore(createPinia()).selection).toBeNull();
    });

    it('does not reinsert a stale provider default into a newer managed catalog', async () => {
        const directory = await api.providers();
        api.providers.mockResolvedValue({ ...directory, managed: true });
        const store = useAgentModelsStore(createPinia());
        store.select('openai', alternate.id);
        await store.ensureProviders();
        expect(store.activeModel.id).toBe(alternate.id);

        const replacement = { id: 'writer', label: '写作', efforts: [] };
        api.models.mockResolvedValueOnce({ source: 'managed', models: [replacement] });
        await store.loadCatalog('openai');
        expect(store.modelsFor('openai')).toEqual([replacement]);
        expect(store.requestSelection).toEqual({ mode: 'AUTO', effort: 'medium' });
    });

    it('defaults to Auto with a flat picker and keeps a saved fixed model across reloads', async () => {
        const store = useAgentModelsStore(createPinia());
        expect(store.requestSelection).toEqual({ mode: 'AUTO', effort: 'medium' });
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
        expect(document.activeElement).toBe(dialog().get('input[type=range]').element);
        expect(dialog().get('input[type=range]').attributes('max')).toBe('2');
        await dialog().get('[aria-label="快速响应，切换到普通强度"]').trigger('click');
        expect(preferences.requestSelection).toEqual({ mode: 'AUTO', effort: 'low' });
        await dialog().get('[aria-label="重置为中等强度"]').trigger('click');
        expect(preferences.requestSelection.effort).toBe('medium');
        await dialog().get('input[type=range]').setValue('2');
        expect(useAgentModelsStore(createPinia()).requestSelection).toEqual({ mode: 'AUTO', effort: 'high' });
        await dialog().get('.model-heading').trigger('click');
        await flushPromises();

        const options = dialog().findAll('.model-item');
        expect(options.map(item => item.text())).toEqual(['自动选择', 'DeepSeek Flash', 'GPT 5.4']);
        expect(options[0].attributes('aria-pressed')).toBe('true');
        expect(dialog().find('input[type="search"]').exists()).toBe(false);
        expect(dialog().text()).not.toContain('服务端默认');
        expect(dialog().find('.provider-label').exists()).toBe(false);
        expect(document.activeElement).toBe(options[0].element);
        await options[0].trigger('keydown', { key: 'ArrowUp' });
        expect(document.activeElement).toBe(options[2].element);

        await options[2].trigger('click');
        const restored = useAgentModelsStore(createPinia());
        expect(restored.requestSelection.effort).toBeNull();
        await restored.ensureProviders();
        expect(restored.requestSelection).toEqual({
            providerId: 'openai', modelId: 'gpt-5.4', effort: 'high'
        });
        await dialog().get('.model-heading').trigger('click');
        await dialog().get('.model-item').trigger('click');
        expect(preferences.requestSelection).toEqual({ mode: 'AUTO', effort: 'high' });
        await dialog().get('input').trigger('keydown', { key: 'Escape' });
        expect(document.activeElement).toBe(picker.get('.model-trigger').element);
        picker.unmount();
    });

    it('keeps model switching available when a fixed model has no effort support', async () => {
        const pinia = createPinia();
        const store = useAgentModelsStore(pinia);
        store.select('openai', 'basic');
        const picker = mount(ModelPicker, { global: { plugins: [pinia], stubs: { Teleport: true } } });
        await picker.get('.model-trigger').trigger('click');
        await flushPromises();
        expect(picker.find('input[type=range]').exists()).toBe(false);
        expect(picker.get('.model-status').text()).toContain('不支持调整');
        expect(store.requestSelection.effort).toBeNull();
        await picker.get('.model-heading').trigger('click');
        expect(picker.find('.model-list').exists()).toBe(true);
        picker.unmount();
    });

    it('uses the default model when the directory lacks Auto support', async () => {
        const store = useAgentModelsStore(createPinia());
        await store.ensureProviders();
        expect(store.canSelectAuto).toBe(false);
        expect(store.requestSelection).toEqual({ providerId: 'deepseek', modelId: 'deepseek-flash', effort: 'high' });
    });

    it('normalizes a saved vendor-specific effort and picks an advertised value', async () => {
        localStorage.setItem('chat-book.agent-models.v1', JSON.stringify({
            selection: { providerId: 'deepseek', modelId: model.id }, effort: 'max'
        }));
        const store = useAgentModelsStore(createPinia());
        await store.ensureProviders();
        expect(store.activeEffort).toBe('high');
        expect(store.requestSelection.effort).toBe('max');

        api.models.mockResolvedValue({ models: [{ ...model, efforts: ['none', 'minimal', 'max'] }] });
        await store.loadCatalog('deepseek');
        expect(store.activeEffort).toBe('high');
        expect(store.requestSelection.effort).toBe('max');
        store.selectEffort('low');
        expect(store.requestSelection.effort).toBe('minimal');
    });
});
