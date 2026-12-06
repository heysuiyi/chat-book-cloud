// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount, RouterLinkStub } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import router from '@/router/index.js';
import request from '@/utils/http.js';
import ReaderRecommendationFeedback from './ReaderRecommendationFeedback.vue';
import UserProfile from './UserProfile.vue';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), delete: vi.fn() } }));

const listPath = '/article/recommendation-feedback/not-interested';
const markedAt = '2026-12-06T12:00:00';
const available = { articleId: 71, markedAt, available: true, title: 'Redis 缓存排查' };
const unavailable = { articleId: 73, markedAt, available: false };
const openPage = () => mount(ReaderRecommendationFeedback, { global: { stubs: { RouterLink: RouterLinkStub } } });

enableAutoUnmount(afterEach);
beforeEach(() => {
    vi.resetAllMocks();
    localStorage.clear();
    vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
});
afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
});

it('requires login for a direct visit and returns to the requested feedback page', async () => {
    const path = '/profile/recommendation-feedback';
    await router.push(path);
    expect(router.currentRoute.value).toMatchObject({ name: 'Login', query: { next: path } });
    localStorage.setItem('token', 'signed-in');
    await router.push(path);
    expect(router.currentRoute.value.name).toBe('ReaderRecommendationFeedback');
});

it('opens feedback management from the personal profile', async () => {
    localStorage.setItem('token', 'signed-in');
    request.get.mockResolvedValue({});
    await router.push({ name: 'Profile' });
    const profile = mount(UserProfile, { global: { plugins: [router] } });
    await flushPromises();
    const entry = profile.get('a[href="/profile/recommendation-feedback"]');
    expect(entry.text()).toBe('推荐反馈');
    await entry.trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.name).toBe('ReaderRecommendationFeedback');
});

it('paginates and only links to available articles', async () => {
    request.get.mockResolvedValueOnce({ list: [available], total: 21 })
        .mockResolvedValueOnce({ list: [unavailable], total: 21 });
    const wrapper = openPage();
    await flushPromises();
    expect(request.get).toHaveBeenNthCalledWith(1, listPath, { params: { pageNo: 1, pageSize: 20 } });
    expect(wrapper.findAllComponents(RouterLinkStub).map(link => link.props('to'))).toEqual([
        { name: 'Profile' }, { name: 'Article', params: { id: 71 } }
    ]);
    expect(wrapper.get('time').attributes('datetime')).toBe(markedAt);

    await wrapper.get('button[aria-label="第 2 页"]').trigger('click');
    await flushPromises();
    expect(request.get).toHaveBeenNthCalledWith(2, listPath, { params: { pageNo: 2, pageSize: 20 } });
    expect(wrapper.get('li').text()).toContain('文章已不可用');
    expect(wrapper.get('li').find('a').exists()).toBe(false);
    expect(wrapper.get('[aria-current="page"]').text()).toBe('2');
});

it('undoes the inaccessible article and returns to the last remaining page', async () => {
    request.get.mockResolvedValueOnce({ list: [available], total: 21 })
        .mockResolvedValueOnce({ list: [unavailable], total: 21 })
        .mockResolvedValueOnce({ list: [], total: 20 })
        .mockResolvedValueOnce({ list: [available], total: 20 });
    request.delete.mockResolvedValue();
    const wrapper = openPage();
    await flushPromises();
    await wrapper.get('button[aria-label="第 2 页"]').trigger('click');
    await flushPromises();
    await wrapper.get('li button').trigger('click');
    await flushPromises();

    expect(request.delete).toHaveBeenCalledExactlyOnceWith(`${listPath}/73`);
    expect(request.get.mock.calls.map(([, options]) => options.params.pageNo)).toEqual([1, 2, 2, 1]);
    expect(wrapper.get('li').text()).toContain(available.title);
    expect(wrapper.find('nav').exists()).toBe(false);
});

it('keeps a record on undo failure, guards duplicate submission, and allows retry', async () => {
    let rejectUndo;
    request.get.mockResolvedValueOnce({ list: [available], total: 1 })
        .mockResolvedValueOnce({ list: [], total: 0 });
    request.delete.mockReturnValueOnce(new Promise((_, reject) => { rejectUndo = reject; })).mockResolvedValueOnce();
    const wrapper = openPage();
    await flushPromises();
    const undo = wrapper.get('li button');
    await undo.trigger('click');
    expect(undo.attributes()).toHaveProperty('disabled');
    await undo.trigger('click');
    expect(request.delete).toHaveBeenCalledTimes(1);
    rejectUndo(new Error('offline'));
    await flushPromises();
    expect(wrapper.get('li').text()).toContain(available.title);
    expect(wrapper.get('[role="alert"]').text()).toBe('撤销失败，请重试');

    await undo.trigger('click');
    await flushPromises();
    expect(request.delete).toHaveBeenLastCalledWith(`${listPath}/71`);
    expect(wrapper.get('.ui-request-state [role="status"]').text()).toBe('暂无「不感兴趣」记录');
});

it('retries the list after a successful undo followed by a failed refresh', async () => {
    request.get.mockResolvedValueOnce({ list: [available], total: 1 })
        .mockRejectedValueOnce(new Error('offline'))
        .mockResolvedValueOnce({ list: [], total: 0 });
    request.delete.mockResolvedValue();
    const wrapper = openPage();
    await flushPromises();
    await wrapper.get('li button').trigger('click');
    await flushPromises();
    expect(wrapper.get('[role="alert"]').text()).toBe('推荐反馈加载失败');
    expect(wrapper.get('.reader-feedback__result [role="status"]').text()).toBe('已撤销「不感兴趣」。');
    expect(wrapper.find('li').exists()).toBe(false);

    await wrapper.get('button').trigger('click');
    await flushPromises();
    expect(request.delete).toHaveBeenCalledTimes(1);
    expect(wrapper.get('.ui-request-state [role="status"]').text()).toBe('暂无「不感兴趣」记录');
});

it('preserves keyboard focus and links to the home recommendations after undo', async () => {
    localStorage.setItem('token', 'signed-in');
    request.get.mockResolvedValueOnce({ list: [available], total: 1 })
        .mockResolvedValueOnce({ list: [], total: 0 });
    request.delete.mockResolvedValue();
    await router.push({ name: 'ReaderRecommendationFeedback' });
    const wrapper = mount(ReaderRecommendationFeedback, { attachTo: document.body, global: { plugins: [router] } });
    await flushPromises();
    const undo = wrapper.get('li button');
    undo.element.focus();
    await undo.trigger('click');
    await flushPromises();

    expect(document.activeElement).toBe(wrapper.get('h1').element);
    expect(wrapper.get('.reader-feedback__result a').attributes('href')).toBe('/');
});
