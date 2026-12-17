// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import WritingMemoryPanel from './WritingMemoryPanel.vue';
import request from '@/utils/http.js';
import { notify } from '@/utils/feedback.js';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), put: vi.fn(), delete: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn(), info: vi.fn() } }));
enableAutoUnmount(afterEach);
afterEach(() => vi.clearAllMocks());

const choices = () => document.querySelectorAll('[role="menuitemradio"]');

it('loads on open, saves explicitly chosen styles and rechecks before inserting', async () => {
    const panel = mount(WritingMemoryPanel, { attachTo: document.body, props: { sessionId: 42 } });
    const trigger = panel.get('.memory-trigger');
    expect(request.get).not.toHaveBeenCalled();
    request.get.mockResolvedValue({ style: null });
    await trigger.trigger('keydown', { key: 'ArrowDown' });
    await flushPromises();
    expect(request.get).toHaveBeenCalledWith('/agent/writing-memory', { params: { sessionId: 42 } });
    expect(document.activeElement).toBe(choices()[0]);
    expect(choices()).toHaveLength(3);
    choices()[0].click();
    await flushPromises();
    expect(request.put).toHaveBeenCalledWith('/agent/writing-memory', { sessionId: 42, style: 'CONCISE' });
    expect(choices()[0].getAttribute('aria-checked')).toBe('true');
    expect(panel.emitted('apply')).toBeUndefined();
    request.get.mockResolvedValue({ style: 'STEP_BY_STEP' });
    document.querySelector('.memory-actions .ui-dropdown-item').click();
    await flushPromises();
    expect(panel.emitted('apply')).toEqual([['本次文章写作偏好：按步骤讲解']]);
    expect(trigger.text()).toBe('按步骤讲解');
    expect(trigger.attributes('aria-expanded')).toBe('false');

    await trigger.trigger('click');
    await flushPromises();
    expect(choices()[2].getAttribute('aria-checked')).toBe('true');
    document.querySelector('.memory-actions button').click();
    await flushPromises();
    expect(request.delete).toHaveBeenCalledWith('/agent/writing-memory', { params: { sessionId: 42 } });
    expect(document.querySelector('.memory-actions .ui-dropdown-item').disabled).toBe(true);
    expect(trigger.text()).toBe('写作偏好');
});

it('keeps the saved checkmark if a change fails and restores keyboard focus on Escape', async () => {
    request.get.mockResolvedValue({ style: 'EXAMPLES_FIRST' });
    request.put.mockRejectedValueOnce(new Error('保存失败'));
    const panel = mount(WritingMemoryPanel, { attachTo: document.body, props: { sessionId: 15 } });
    const trigger = panel.get('.memory-trigger');
    await trigger.trigger('click');
    await flushPromises();
    choices()[0].click();
    await flushPromises();
    expect(choices()[1].getAttribute('aria-checked')).toBe('true');
    expect(notify.error).toHaveBeenCalledWith('保存失败');
    choices()[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await flushPromises();
    expect(document.activeElement).toBe(trigger.element);
    expect(choices()).toHaveLength(0);
});
