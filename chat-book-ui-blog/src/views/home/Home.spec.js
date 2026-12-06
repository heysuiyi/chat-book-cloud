// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { createMemoryHistory, createRouter, createWebHistory } from 'vue-router';
import { afterEach, expect, it, vi } from 'vitest';
import {
    getFilteredArticles, getHotPage, getLatestArticles, getSystemRecommendPage, setArticleNotInterested
} from '@/views/article/_domain/article.js';
import Home from './Home.vue';

vi.mock('@/views/article/_domain/article.js', () => ({
    getFilteredArticles: vi.fn(),
    getHotPage: vi.fn(),
    getLatestArticles: vi.fn(),
    getSystemRecommendPage: vi.fn(),
    getUserCollectPage: vi.fn(),
    setArticleNotInterested: vi.fn()
}));

let wrapper;
afterEach(() => {
    wrapper?.unmount();
    vi.resetAllMocks();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.useRealTimers();
    localStorage.removeItem('token');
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

    const sortButton = label => wrapper.findAll('.sort-control button').find(button => button.text() === label);
    expect(getSystemRecommendPage).toHaveBeenCalledWith(1, 15);
    expect(getLatestArticles).not.toHaveBeenCalled();
    expect(sortButton('推荐').attributes('aria-pressed')).toBe('true');

    const nextPage = wrapper.get('nav.pagination a');
    expect(nextPage.attributes('href')).toBe('/?page=2');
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

    await sortButton('最新').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.query).toEqual({ sort: 'latest' });
    expect(getLatestArticles).toHaveBeenCalledWith(1, 15);
    expect(sortButton('最新').attributes('aria-pressed')).toBe('true');

    await sortButton('推荐').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.query).toEqual({});
    expect(getSystemRecommendPage).toHaveBeenLastCalledWith(1, 15);
    expect(sortButton('推荐').attributes('aria-pressed')).toBe('true');
});

it('shows the current recommendation reasons and clears them when the list changes', async () => {
    const router = createRouter({
        history: createMemoryHistory(),
        routes: [
            { path: '/', name: 'Home', component: Home },
            { path: '/article/:id', name: 'Article', component: { template: '<div />' } }
        ]
    });
    await router.push('/');
    const posts = [
        { id: 17, title: '作者文章' },
        { id: 42, title: '主题文章' },
        { id: 43, title: '公共文章' },
        { id: 44, title: '未知来源文章' },
        { id: 45, title: '缺少主题名称的文章' }
    ];
    getSystemRecommendPage
        .mockResolvedValueOnce({
            list: posts, total: 20,
            followReasons: { 17: 'FOLLOWED_AUTHOR', 42: 'FOLLOWED_TOPIC', 44: 'UNKNOWN', 45: 'FOLLOWED_TOPIC' },
            followedTopics: { 17: [{ name: '仅主题说明可读' }], 42: [{ name: 'Redis' }, { name: '缓存' }, { name: '额外主题' }] }
        })
        .mockResolvedValueOnce({ list: [posts[0]], total: 20 });
    getLatestArticles.mockResolvedValue({
        list: [posts[1]], total: 1, followReasons: { 42: 'FOLLOWED_TOPIC' }
    });
    getFilteredArticles.mockResolvedValue({
        list: [posts[0]], total: 1, followReasons: { 17: 'FOLLOWED_AUTHOR' }
    });
    wrapper = mount(Home, { global: { plugins: [router], stubs: { ArticleTagFilter: true } } });
    await flushPromises();

    const reasons = () => wrapper.findAll('.row-recommendation-reason').map(reason => reason.text());
    expect(reasons()).toEqual(['来自你关注的作者', '来自你关注的主题 · Redis、缓存', '来自你关注的主题']);
    const card = id => wrapper.findAll('.article-row')
        .find(row => row.find(`a[href="/article/${id}"]`).exists());
    expect(card(17).get('.row-recommendation-reason').text()).toBe('来自你关注的作者');
    expect(card(42).get('.row-recommendation-reason').text()).toBe('来自你关注的主题 · Redis、缓存');
    expect(card(45).get('.row-recommendation-reason').text()).toBe('来自你关注的主题');

    await router.push('/?page=2');
    await flushPromises();
    expect(card(17)).toBeDefined();
    expect(reasons()).toEqual([]);

    await router.push('/?sort=latest');
    await flushPromises();
    expect(card(42)).toBeDefined();
    expect(reasons()).toEqual([]);

    await router.push('/?q=Redis');
    await flushPromises();
    expect(card(17)).toBeDefined();
    expect(reasons()).toEqual([]);
});

it('reports foreground visibility and title clicks against the returned recommendation batch', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    const send = vi.fn().mockResolvedValue({ ok: true });
    vi.stubGlobal('fetch', send);
    let notify;
    let hidden = false;
    vi.spyOn(document, 'hidden', 'get').mockImplementation(() => hidden);
    vi.stubGlobal('IntersectionObserver', class {
        constructor(callback) { notify = callback; }
        observe() {}
        unobserve() {}
        disconnect() {}
        takeRecords() { return []; }
    });

    const router = createRouter({
        history: createWebHistory(),
        routes: [
            { path: '/', name: 'Home', component: Home },
            { path: '/article/:id', name: 'Article', component: { template: '<div />' } }
        ]
    });
    await router.push('/?sort=recommend');
    getSystemRecommendPage.mockResolvedValue({
        list: [{ id: 17, title: 'Redis 排查' }, { id: 42, title: 'Java 进阶' }],
        total: 2,
        recommendationId: 'dfe351dc-340f-47fc-8ef1-b159b0ac9424'
    });
    wrapper = mount(Home, { global: { plugins: [router], stubs: { ArticleTagFilter: true } } });
    await flushPromises();

    const card = wrapper.get('[data-recommended-article-id="17"]').element;
    const showCard = ratio => notify([{ target: card, isIntersecting: ratio > 0, intersectionRatio: ratio }]);
    const changeVisibility = value => {
        hidden = value;
        document.dispatchEvent(new Event('visibilitychange'));
    };
    showCard(0.49);
    vi.advanceTimersByTime(2000);
    expect(send).not.toHaveBeenCalled();

    showCard(0.5);
    vi.advanceTimersByTime(900);
    changeVisibility(true);
    vi.advanceTimersByTime(2000);
    expect(send).not.toHaveBeenCalled();

    changeVisibility(false);
    showCard(0.5);
    vi.advanceTimersByTime(999);
    showCard(0);
    vi.advanceTimersByTime(2000);
    expect(send).not.toHaveBeenCalled();

    showCard(0.5);
    vi.advanceTimersByTime(1000);
    showCard(0.6);
    vi.advanceTimersByTime(1000);
    expect(send).toHaveBeenCalledTimes(1);

    await wrapper.get('[data-recommended-article-id="42"] a[href="/article/42"]').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.name).toBe('Article');
    expect(router.options.history.state.articleRecommendation).toEqual({
        batchId: 'dfe351dc-340f-47fc-8ef1-b159b0ac9424',
        articleId: '42',
        surface: 'home'
    });
    expect(send).toHaveBeenCalledTimes(2);
    expect(send.mock.calls.map(([, options]) => Object.fromEntries(options.body))).toEqual([
        { recommendationId: 'dfe351dc-340f-47fc-8ef1-b159b0ac9424', articleId: '17', event: 'IMPRESSION' },
        { recommendationId: 'dfe351dc-340f-47fc-8ef1-b159b0ac9424', articleId: '42', event: 'CLICK' }
    ]);
    expect(send.mock.calls[1][0]).toMatch(/\/api\/article\/homeRecommendationEvent$/);
    expect(send.mock.calls[1][1]).toMatchObject({ keepalive: true, credentials: 'omit' });
});

async function mountFeedbackList() {
    const router = createRouter({
        history: createMemoryHistory(),
        routes: [
            { path: '/', name: 'Home', component: Home },
            { path: '/article/:id', name: 'Article', component: { template: '<div />' } }
        ]
    });
    await router.push('/');
    wrapper = mount(Home, {
        attachTo: document.body,
        global: { plugins: [router], stubs: { ArticleTagFilter: true } }
    });
    await flushPromises();
    return router;
}

it('limits feedback to the signed-in recommendation list', async () => {
    const result = { list: [{ id: 17, title: 'Redis 排查', viewCount: 11, commentCount: 4 }], total: 1 };
    getSystemRecommendPage.mockResolvedValue(result);
    getLatestArticles.mockResolvedValue(result);
    const router = await mountFeedbackList();
    const action = 'button[aria-label="对「Redis 排查」不感兴趣"]';
    expect(wrapper.find(action).exists()).toBe(false);

    localStorage.setItem('token', 'test-token');
    window.dispatchEvent(new StorageEvent('storage', { key: 'token', newValue: 'test-token' }));
    await flushPromises();
    const stats = wrapper.get('.row-stats');
    const button = stats.get(action);
    expect(stats.element.lastElementChild).toBe(button.element);
    expect(stats.findAll('.ui-icon')).toHaveLength(3);
    expect(button.get('svg').attributes('aria-hidden')).toBe('true');
    expect(button.attributes('title')).toBe('不感兴趣');
    expect(button.text()).toBe('');

    await router.push('/?sort=latest');
    await flushPromises();
    expect(wrapper.find(action).exists()).toBe(false);
    expect(setArticleNotInterested).not.toHaveBeenCalled();
});

it('hides a saved dismissal without recording an impression and refreshes the list after undo', async () => {
    localStorage.setItem('token', 'test-token');
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    vi.spyOn(document, 'hidden', 'get').mockReturnValue(false);
    const send = vi.fn().mockResolvedValue({ ok: true });
    vi.stubGlobal('fetch', send);
    let observe;
    vi.stubGlobal('IntersectionObserver', class {
        constructor(callback) { observe = callback; }
        observe() {}
        unobserve() {}
        disconnect() {}
        takeRecords() { return []; }
    });
    const post = { id: 17, title: 'Redis 排查' };
    getSystemRecommendPage
        .mockResolvedValueOnce({ list: [post], total: 1, recommendationId: 'original-batch' })
        .mockResolvedValueOnce({ list: [post], total: 1, recommendationId: 'restored-batch' });
    setArticleNotInterested.mockResolvedValue(undefined);
    await mountFeedbackList();
    const article = wrapper.get('[data-recommended-article-id="17"]').element;
    observe([{ target: article, isIntersecting: true, intersectionRatio: 0.5 }]);

    await wrapper.get('button[aria-label="对「Redis 排查」不感兴趣"]').trigger('click');
    await flushPromises();
    vi.advanceTimersByTime(1000);
    expect(setArticleNotInterested).toHaveBeenCalledExactlyOnceWith(17, true);
    expect(getSystemRecommendPage).toHaveBeenCalledTimes(1);
    expect(wrapper.find('a[href="/article/17"]').exists()).toBe(false);
    expect(wrapper.text()).toContain('已从推荐中隐藏');
    expect(send).not.toHaveBeenCalled();
    const undo = wrapper.get('button[aria-label="撤销「Redis 排查」的不感兴趣"]');
    expect(document.activeElement).toBe(undo.element);

    await undo.trigger('click');
    await flushPromises();
    expect(setArticleNotInterested).toHaveBeenLastCalledWith(17, false);
    expect(getSystemRecommendPage).toHaveBeenCalledTimes(2);
    expect(wrapper.get('a[href="/article/17"]').text()).toBe('Redis 排查');
    expect(wrapper.text()).not.toContain('已从推荐中隐藏');
});

it('leaves a failed dismissal visible so the reader can retry', async () => {
    localStorage.setItem('token', 'test-token');
    getSystemRecommendPage.mockResolvedValue({ list: [{ id: 17, title: 'Redis 排查' }], total: 1 });
    setArticleNotInterested.mockRejectedValue(new Error('offline'));
    await mountFeedbackList();
    const action = wrapper.get('button[aria-label="对「Redis 排查」不感兴趣"]');
    await action.trigger('click');
    await flushPromises();

    expect(wrapper.get('[role="alert"]').text()).toBe('保存失败，请重试');
    expect(wrapper.get('a[href="/article/17"]').text()).toBe('Redis 排查');
    expect(action.attributes()).not.toHaveProperty('disabled');
    expect(getSystemRecommendPage).toHaveBeenCalledTimes(1);
});

it('loads the server-filtered list when the recommendation page is reopened', async () => {
    localStorage.setItem('token', 'test-token');
    getSystemRecommendPage
        .mockResolvedValueOnce({ list: [{ id: 17, title: 'Redis 排查' }], total: 1 })
        .mockResolvedValueOnce({ list: [], total: 0 });
    setArticleNotInterested.mockResolvedValue(undefined);
    await mountFeedbackList();
    await wrapper.get('button[aria-label="对「Redis 排查」不感兴趣"]').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('已从推荐中隐藏');
    wrapper.unmount();

    await mountFeedbackList();
    expect(wrapper.text()).not.toContain('Redis 排查');
    expect(wrapper.text()).not.toContain('已从推荐中隐藏');
    expect(wrapper.text()).toContain('这里还没有文章');
    expect(getSystemRecommendPage).toHaveBeenCalledTimes(2);
});
