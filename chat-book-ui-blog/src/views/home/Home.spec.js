// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { createMemoryHistory, createRouter } from 'vue-router';
import { afterEach, expect, it, vi } from 'vitest';
import {
    getFilteredArticles, getHotPage, getLatestArticles, getSystemRecommendPage
} from '@/views/article/_domain/article.js';
import Home from './Home.vue';

vi.mock('@/views/article/_domain/article.js', () => ({
    getFilteredArticles: vi.fn(),
    getHotPage: vi.fn(),
    getLatestArticles: vi.fn(),
    getSystemRecommendPage: vi.fn(),
    getUserCollectPage: vi.fn()
}));

let wrapper;
afterEach(() => {
    wrapper?.unmount();
    vi.resetAllMocks();
});

it('keeps recommendations pageable and routes explicit filters to article search', async () => {
    const router = createRouter({
        history: createMemoryHistory(),
        routes: [{ path: '/', name: 'Home', component: Home }]
    });
    await router.push('/');
    getLatestArticles.mockResolvedValue({ list: [], total: 0 });
    getHotPage.mockResolvedValue({ list: [], total: 0 });
    getSystemRecommendPage.mockResolvedValue({ list: [{ id: 42 }], total: 16 });
    getFilteredArticles.mockResolvedValue({ list: [], total: 0 });
    wrapper = mount(Home, {
        global: { plugins: [router], stubs: { ArticleListCard: true, ArticleTagFilter: true } }
    });
    await flushPromises();

    expect(getLatestArticles).toHaveBeenCalledWith(1, 15);
    const sortButton = label => wrapper.findAll('.sort-control button').find(button => button.text() === label);
    await sortButton('推荐').trigger('click');
    await flushPromises();
    expect(getSystemRecommendPage).toHaveBeenLastCalledWith(1, 15);
    expect(sortButton('推荐').attributes('aria-pressed')).toBe('true');

    const nextPage = wrapper.get('nav.pagination a');
    expect(nextPage.attributes('href')).toBe('/?sort=recommend&page=2');
    await nextPage.trigger('click');
    await flushPromises();
    expect(getSystemRecommendPage).toHaveBeenLastCalledWith(2, 15);

    await wrapper.get('input[type="search"]').setValue('Redis');
    await wrapper.get('form[role="search"]').trigger('submit');
    await flushPromises();
    expect(getFilteredArticles).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 15, keyword: 'Redis' });
    expect(router.currentRoute.value.query).toEqual({ q: 'Redis' });

    await router.push({ name: 'Home', query: { tag: 'Java', sort: 'recommend' } });
    await flushPromises();
    expect(getFilteredArticles).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 15, authorTagName: 'Java' });
    expect(wrapper.find('.sort-control').exists()).toBe(false);
    expect(getSystemRecommendPage).toHaveBeenCalledTimes(2);

    await router.push({ name: 'Home', query: { sort: 'hot' } });
    await flushPromises();
    expect(getHotPage).toHaveBeenCalledWith(1, 15);
});
