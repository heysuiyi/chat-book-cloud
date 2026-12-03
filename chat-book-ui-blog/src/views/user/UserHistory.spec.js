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
        getHistory.mockResolvedValue([]);

        await mountHistory();

        expect(wrapper.text()).toContain('暂无浏览历史');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    });

    it('shows the error state on failure and displays history after retry', async () => {
        getHistory.mockRejectedValueOnce(new Error('浏览历史加载失败'))
            .mockResolvedValueOnce([{ id: 81, title: '历史文章' }]);

        await mountHistory();

        expect(wrapper.get('[role="alert"]').text()).toContain('浏览历史加载失败');
        expect(wrapper.text()).not.toContain('暂无浏览历史');
        await wrapper.get('[role="alert"] button').trigger('click');
        await flushPromises();

        expect(getHistory).toHaveBeenNthCalledWith(2, 1, 10);
        expect(wrapper.text()).toContain('历史文章');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    });

    it('treats an invalid successful response as a loading failure', async () => {
        getHistory.mockResolvedValue(null);

        await mountHistory();

        expect(wrapper.get('[role="alert"]').text()).toContain('浏览历史加载失败');
        expect(wrapper.text()).not.toContain('暂无浏览历史');
    });
});
