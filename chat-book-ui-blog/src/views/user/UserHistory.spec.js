// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getHistory } from '@/views/article/_domain/interaction.js';
import UserHistory from './UserHistory.vue';

vi.mock('@/views/article/_domain/interaction.js', () => ({ getHistory: vi.fn() }));

describe('UserHistory', () => {
    let wrapper;

    beforeEach(() => {
        vi.stubGlobal('IntersectionObserver', class {
            observe() {}
            disconnect() {}
        });
    });

    afterEach(() => {
        wrapper?.unmount();
        vi.unstubAllGlobals();
        vi.resetAllMocks();
    });

    async function mountHistory() {
        wrapper = mount(UserHistory, {
            global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } }
        });
        await flushPromises();
    }

    it('shows the empty state for a successful empty list', async () => {
        getHistory.mockResolvedValue({ items: [], hasMore: false });

        await mountHistory();

        expect(wrapper.text()).toContain('暂无浏览历史');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    });

    it('shows the error state on failure and displays history after retry', async () => {
        let completeRetry;
        getHistory.mockRejectedValueOnce(new Error('浏览历史加载失败'))
            .mockImplementationOnce(() => new Promise(resolve => { completeRetry = resolve; }));

        await mountHistory();

        const alert = wrapper.get('[role="alert"]');
        expect(alert.text()).toBe('浏览历史加载失败');
        expect(wrapper.text()).not.toContain('暂无浏览历史');
        const retry = wrapper.get(`button[aria-describedby="${alert.attributes('id')}"]`);
        expect(retry.text()).toBe('重试');
        await retry.trigger('click');
        expect(getHistory).toHaveBeenNthCalledWith(2, 1, 10);
        expect(wrapper.get('[role="status"]').text()).toBe('正在加载浏览历史…');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);

        completeRetry({ items: [{ id: 81, title: '历史文章' }], hasMore: false });
        await flushPromises();
        expect(wrapper.text()).toContain('历史文章');
        expect(wrapper.find('[role="status"]').exists()).toBe(false);
    });

    it('treats an invalid successful response as a loading failure', async () => {
        getHistory.mockResolvedValue(null);

        await mountHistory();

        expect(wrapper.get('[role="alert"]').text()).toContain('浏览历史加载失败');
        expect(wrapper.text()).not.toContain('暂无浏览历史');
    });

    it('loads the next source page when all articles on the first page are unavailable', async () => {
        getHistory.mockResolvedValueOnce({ items: [], hasMore: true })
            .mockResolvedValueOnce({ items: [{ id: 81, title: '更早的文章' }], hasMore: false });

        await mountHistory();

        expect(getHistory.mock.calls).toEqual([[1, 10], [2, 10]]);
        expect(wrapper.text()).toContain('更早的文章');
        expect(wrapper.text()).not.toContain('加载更多');
    });

    it('retries a failed later page and preserves the earlier scan progress', async () => {
        getHistory.mockResolvedValueOnce({ items: [], hasMore: true })
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValueOnce({ items: [{ id: 81, title: '更早的文章' }], hasMore: false });

        await mountHistory();
        await wrapper.get('button').trigger('click');
        await flushPromises();

        expect(getHistory.mock.calls).toEqual([[1, 10], [2, 10], [2, 10]]);
        expect(wrapper.text()).toContain('更早的文章');
    });

    it('lets the reader continue after a run of empty pages without an observer', async () => {
        vi.stubGlobal('IntersectionObserver', undefined);
        getHistory.mockResolvedValueOnce({ items: [], hasMore: true })
            .mockResolvedValueOnce({ items: [], hasMore: true })
            .mockResolvedValueOnce({ items: [], hasMore: true })
            .mockResolvedValueOnce({ items: [], hasMore: false });

        await mountHistory();
        expect(getHistory).toHaveBeenCalledTimes(3);
        expect(wrapper.text()).not.toContain('暂无浏览历史');
        const next = wrapper.get('button');
        expect(next.text()).toBe('继续查找更早的记录');
        await next.trigger('click');
        await flushPromises();
        expect(getHistory).toHaveBeenLastCalledWith(4, 10);
        expect(wrapper.text()).toContain('暂无浏览历史');
    });
});
