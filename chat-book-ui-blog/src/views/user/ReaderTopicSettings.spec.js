// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import ReaderTopicSettings from './ReaderTopicSettings.vue';

vi.mock('@/utils/http.js', () => ({
    default: { get: vi.fn(), put: vi.fn(), delete: vi.fn() }
}));

const catalog = '/article/reader-topics/catalog';
const topicPath = '/article/reader-topics/7';
const topicRow = (followed = false) => ({ id: 7, name: 'Redis', description: '缓存与存储', followed });

enableAutoUnmount(afterEach);
beforeEach(() => vi.resetAllMocks());

it('saves a follow, reloads it from the catalog, and lets the reader cancel it', async () => {
    let followed = false;
    request.get.mockImplementation(async () => [topicRow(followed)]);
    request.put.mockImplementation(async () => { followed = true; });
    request.delete.mockImplementation(async () => { followed = false; });
    const firstVisit = mount(ReaderTopicSettings);
    await flushPromises();
    expect(request.get).toHaveBeenCalledWith(catalog);
    expect(firstVisit.text()).toContain('缓存与存储');

    await firstVisit.get('button[aria-label="关注 Redis"]').trigger('click');
    await flushPromises();
    expect(request.put).toHaveBeenCalledExactlyOnceWith(topicPath);
    expect(firstVisit.get('button').text()).toBe('取消关注');
    firstVisit.unmount();

    const refreshed = mount(ReaderTopicSettings);
    await flushPromises();
    expect(request.get).toHaveBeenCalledTimes(2);
    await refreshed.get('button[aria-label="取消关注 Redis"]').trigger('click');
    await flushPromises();
    expect(request.delete).toHaveBeenCalledExactlyOnceWith(topicPath);
    expect(refreshed.get('button').text()).toBe('关注');
});

it('prevents duplicate submission and keeps the saved state when a request fails', async () => {
    let fail;
    request.get.mockResolvedValue([topicRow()]);
    request.put.mockReturnValue(new Promise((resolve, reject) => { fail = reject; }));
    const wrapper = mount(ReaderTopicSettings);
    await flushPromises();
    const button = wrapper.get('button');
    await button.trigger('click');
    expect(button.attributes()).toHaveProperty('disabled');
    await button.trigger('click');
    expect(request.put).toHaveBeenCalledTimes(1);
    fail(new Error('offline'));
    await flushPromises();
    expect(wrapper.get('[role="alert"]').text()).toBe('保存失败，请重试');
    expect(button.text()).toBe('关注');
    expect(button.attributes()).not.toHaveProperty('disabled');
});

it('offers a retry when the catalog fails and handles an empty response', async () => {
    request.get.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce([]);
    const wrapper = mount(ReaderTopicSettings);
    await flushPromises();
    expect(wrapper.get('[role="alert"]').text()).toBe('主题加载失败');
    await wrapper.get('button').trigger('click');
    await flushPromises();
    expect(wrapper.get('[role="status"]').text()).toBe('暂无可关注的主题');
});
