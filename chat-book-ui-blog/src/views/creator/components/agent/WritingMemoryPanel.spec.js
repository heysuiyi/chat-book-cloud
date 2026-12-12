// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import WritingMemoryPanel from './WritingMemoryPanel.vue';
import request from '@/utils/http.js';
vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), put: vi.fn(), delete: vi.fn() } }));
it('waits for an explicit read and rechecks before inserting a preference', async () => {
    const panel = mount(WritingMemoryPanel, { props: { sessionId: 42 } });
    expect(request.get).not.toHaveBeenCalled();
    expect(panel.emitted('apply')).toBeUndefined();
    request.get.mockResolvedValue({ style: null });
    panel.element.open = true;
    await vi.waitFor(() => expect(request.get).toHaveBeenCalled());
    await flushPromises();
    await panel.get('select').setValue('CONCISE');
    const [save, apply, remove] = panel.findAll('button');
    await save.trigger('click');
    await flushPromises();
    expect(request.put).toHaveBeenCalledWith('/agent/writing-memory', { sessionId: 42, style: 'CONCISE' });
    request.get.mockResolvedValue({ style: 'STEP_BY_STEP' });
    await apply.trigger('click');
    await flushPromises();
    expect(panel.emitted('apply')).toEqual([['本次文章写作偏好：按步骤讲解']]);
    await remove.trigger('click');
    await flushPromises();
    expect(request.delete).toHaveBeenCalledWith('/agent/writing-memory', { params: { sessionId: 42 } });
    expect(apply.element.disabled).toBe(true);
    panel.unmount();
});
