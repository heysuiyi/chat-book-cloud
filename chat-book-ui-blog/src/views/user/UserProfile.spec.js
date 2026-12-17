// @vitest-environment jsdom
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { RouterView } from 'vue-router';
import router from '@/router/index.js';
import request, { checkLogin } from '@/utils/http.js';
import { confirmAction } from '@/utils/feedback.js';
import UserProfile from './UserProfile.vue';

vi.mock('@/utils/http.js', () => ({ checkLogin: vi.fn(), default: { get: vi.fn(), post: vi.fn(), delete: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ confirmAction: vi.fn(), notify: { success: vi.fn(), error: vi.fn() } }));

const post = { id: 44, title: '我的作品', status: 2, createTime: '2026-02-01', viewCount: 14 };
const dashboard = {
    totals: { articleCount: 78, viewCount: 355, commentCount: 21, collectCount: 6, praiseCount: 4 },
    dailyArticles: Array.from({ length: 365 }, (_, i) => ({
        date: new Date(Date.UTC(2026, 0, 1 + i)).toISOString().slice(0, 10),
        articleCount: i < 5 ? 1 : 0
    })),
    topArticles: [{ articleId: post.id, title: post.title, viewCount: post.viewCount }]
};

const nativeShowModal = HTMLDialogElement.prototype.showModal;
const nativeClose = HTMLDialogElement.prototype.close;
const updateWorkspaceAccountProfile = vi.fn();
enableAutoUnmount(afterEach);
beforeAll(() => {
    HTMLDialogElement.prototype.showModal = function () { this.open = true; };
    HTMLDialogElement.prototype.close = function () { this.open = false; };
});
afterAll(() => {
    HTMLDialogElement.prototype.showModal = nativeShowModal;
    HTMLDialogElement.prototype.close = nativeClose;
});
beforeEach(() => {
    vi.resetAllMocks();
    vi.stubGlobal('scrollTo', vi.fn());
    localStorage.setItem('token', 'test');
    request.get.mockImplementation(async path => {
        if (path === '/user/bySelf') return { username: '作者', id: 10, userId: 20, profile: '个人简介' };
        if (path === '/user/follow/counts') return { fansCount: 5, followCount: 0 };
        if (path === '/article/reader-topics/catalog') return [{ id: 3, name: '设计', followed: false }];
        if (path === '/article/recommendation-feedback/not-interested') return { list: [], total: 0 };
        if (path === '/article/creator/dashboard') return dashboard;
        if (path.startsWith('/user/profile/')) return {
            userId: Number(path.split('/').at(-1)), username: '作者', fansCount: 5, followCount: 3
        };
        if (path === '/article/authorArticlePage') return { list: [post], total: 78 };
        if (path === '/article/creator/activity') return { ...dashboard.totals, dailyArticles: dashboard.dailyArticles };
        if (path === '/interaction/foot/history-page') return { items: [], hasMore: false };
    });
    request.post.mockResolvedValue({ list: [post], total: 78 });
});
afterEach(() => {
    vi.unstubAllGlobals();
    localStorage.clear();
});

async function openProfile(path = '/profile') {
    await router.push(path);
    mount(UserProfile, {
        attachTo: document.body,
        global: { plugins: [router], provide: { updateWorkspaceAccountProfile } }
    });
    await flushPromises();
    return new DOMWrapper(document.body);
}

async function clickText(wrapper, selector, text) {
    await wrapper.findAll(selector).find(item => item.text() === text).trigger('click');
    await flushPromises();
}

it('keeps the published total independent from the preview and shares only the public user ID', async () => {
    const profile = await openProfile();
    expect(profile.get('h1').text()).toBe('作者');
    expect(profile.get('[aria-label="个人数据"]').text()).toContain('已发布78');
    expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/userArticlePage', { pageNo: 1, pageSize: 3 });
    expect(request.get).toHaveBeenCalledWith('/article/creator/dashboard');
    expect(profile.get('[aria-label="查看公开主页"]').attributes()).toMatchObject({
        href: '/people/20', target: '_blank', rel: 'noopener noreferrer'
    });
    await profile.get('[aria-label="分享公开主页"]').trigger('click');
    expect(profile.get('[aria-label="公开主页链接"]').element.value).toBe(window.location.origin + '/people/20');
    await profile.get('input[type="search"]').setValue('  林间  ');
    await profile.get('form[role="search"]').trigger('submit');
    await vi.waitFor(() => expect(router.currentRoute.value).toMatchObject({ name: 'UserSearch', query: { q: '林间' } }));
});

it('links the profile creation action to a new AI conversation', async () => {
    const profile = await openProfile();
    const create = profile.get('a[aria-label="AI 共创"]');
    expect(create.text()).toBe('AI 共创');
    expect(create.attributes('href')).toBe('/creative/agent');
});

async function openAuthor(userId) {
    await router.push('/people/' + userId);
    const page = mount(RouterView, { global: { plugins: [router] } });
    await flushPromises();
    return page;
}

it('opens shared profiles outside the workspace without signing in or loading private data', async () => {
    localStorage.clear();
    const page = await openAuthor(20);
    expect(page.get('main h1').text()).toBe('作者');
    expect(page.get('[aria-label="已发布的文章"] a').attributes('href')).toBe('/article/44');
    expect(page.find('.workspace-navigation').exists()).toBe(false);
    expect(page.find('a[href="/profile"]').exists()).toBe(false);
    expect(page.get('[aria-label="作者数据"]').text()).toContain('关注3粉丝5已发布78获赞4阅读355');
    expect(page.find('.profile-metrics button').exists()).toBe(false);
    expect(page.findAll('.calendar-cells button')).toHaveLength(365);
    expect(request.get.mock.calls).toEqual([
        ['/user/profile/20'], ['/article/authorArticlePage', { params: { userId: 20, pageNo: 1, pageSize: 10 } }],
        ['/article/creator/activity', { params: { userId: 20 } }]
    ]);
    await clickText(page, 'button', '关注作者');
    expect(checkLogin).toHaveBeenCalledOnce();
    expect(request.post).not.toHaveBeenCalled();
});

it('keeps public articles readable when activity is unavailable, then retries only the statistics', async () => {
    localStorage.clear();
    const baseGet = request.get.getMockImplementation();
    request.get.mockImplementation(async (path, options) => {
        if (path === '/article/creator/activity') throw new Error('offline');
        return baseGet(path, options);
    });
    const page = await openAuthor(20);
    expect(page.get('[role="alert"]').text()).toBe('创作数据暂不可用');
    expect(page.find('.profile-metrics').exists()).toBe(false);
    expect(page.get('[aria-label="已发布的文章"]').text()).toContain(post.title);
    request.get.mockClear().mockImplementation(baseGet);
    await clickText(page, 'button', '重试');
    expect(request.get).toHaveBeenCalledExactlyOnceWith('/article/creator/activity', { params: { userId: 20 } });
    expect(page.findAll('.calendar-cells button')).toHaveLength(365);
});

it('only offers follow on other authors and updates the fan count', async () => {
    checkLogin.mockReturnValue(true);
    const baseGet = request.get.getMockImplementation();
    let relation = -1;
    request.get.mockImplementation(async (path, options) => path === '/user/relation/10' ? relation : baseGet(path, options));
    const page = await openAuthor(20);
    expect(page.find('.public-profile__follow').exists()).toBe(false);
    await router.push('/people/10');
    await flushPromises();
    relation = 0;
    await clickText(page, 'button', '关注作者');
    expect(request.post).toHaveBeenCalledWith('/user/follow/10');
    expect(page.get('.profile-metrics').text()).toContain('粉丝6');
    relation = -1;
    await clickText(page, 'button', '已关注 · 取消关注');
    expect(request.delete).toHaveBeenCalledWith('/user/follow/10');
    expect(page.get('.profile-metrics').text()).toContain('粉丝5');
});

it('edits a copy of the profile and updates the page and account menu only after saving', async () => {
    const profile = await openProfile('/profile?tab=articles');
    const edit = profile.get('button[aria-label="编辑资料"]');
    await edit.trigger('click');
    expect(profile.get('dialog[open] h2').text()).toBe('编辑资料');
    await profile.get('#profile-username').setValue('未保存');
    await clickText(profile, 'dialog[open] button', '取消');
    expect(profile.get('h1').text()).toBe('作者');
    expect(updateWorkspaceAccountProfile).not.toHaveBeenCalled();
    await edit.trigger('click');
    expect(profile.get('#profile-username').element.value).toBe('作者');
    await profile.get('#profile-username').setValue('新名字');
    await profile.get('#profile-bio').setValue('新简介');
    request.post.mockRejectedValueOnce(new Error('offline'));
    await profile.get('dialog[open] form').trigger('submit');
    await flushPromises();
    expect(request.post).toHaveBeenLastCalledWith('/user/update', expect.objectContaining({ username: '新名字', profile: '新简介' }));
    expect(profile.get('dialog[open] [role="alert"]').text()).toContain('保存失败');
    expect(profile.get('h1').text()).toBe('作者');
    await profile.get('dialog[open] form').trigger('submit');
    await flushPromises();
    expect(request.post).toHaveBeenLastCalledWith('/user/update', expect.objectContaining({ username: '新名字', profile: '新简介' }));
    expect(profile.find('dialog[open]').exists()).toBe(false);
    expect(profile.get('h1').text()).toBe('新名字');
    expect(updateWorkspaceAccountProfile).toHaveBeenCalledWith(expect.objectContaining({ userId: 20, username: '新名字' }));
    expect(router.currentRoute.value.fullPath).toBe('/profile?tab=articles');
});

it.each([
    ['主题关注', '/article/reader-topics/catalog', '设计'],
    ['推荐反馈', '/article/recommendation-feedback/not-interested', '暂无「不感兴趣」记录']
])('opens %s on demand and keeps the active draft filter after dismissal', async (title, path, content) => {
    const profile = await openProfile('/profile?tab=articles');
    await clickText(profile, 'button', '草稿');
    expect(request.get.mock.calls.some(([url]) => url === path)).toBe(false);
    await clickText(profile, '.profile-preferences button', title);
    const dialog = profile.get('dialog[open]');
    expect(dialog.get('h2').text()).toBe(title);
    expect(dialog.text()).toContain(content);
    await dialog.trigger('cancel');
    expect(profile.find('dialog[open]').exists()).toBe(false);
    expect(profile.get('[aria-label="草稿列表"]').exists()).toBe(true);
    expect(router.currentRoute.value.fullPath).toBe('/profile?tab=articles');
});

it('keeps the first and last partial weeks and supports keyboard exploration', async () => {
    const profile = await openProfile();
    const cells = () => profile.findAll('.calendar-cells button');
    expect(cells()).toHaveLength(365);
    expect(cells().at(-1).attributes('tabindex')).toBe('0');
    await cells().at(-1).trigger('keydown', { key: 'ArrowLeft' });
    expect(document.activeElement).toBe(cells().at(-8).element);
    await clickText(profile, 'button', '每周');
    expect(cells()).toHaveLength(53);
    expect(cells()[0].attributes('aria-label')).toBe('2026-01-01 至 2026-01-04，创作 4 篇');
    expect(cells()[1].attributes('aria-label')).toContain('创作 1 篇');
    expect(cells().at(-1).attributes('aria-label')).toContain('2026-12-31');
    expect(profile.text()).toContain('累计创作 5 篇');
});

it('guards article management and switches between statistics and articles on the profile', async () => {
    localStorage.clear();
    await router.push('/profile?tab=articles');
    expect(router.currentRoute.value).toMatchObject({ name: 'Login', query: { next: '/profile?tab=articles' } });
    localStorage.setItem('token', 'test');
    const profile = await openProfile('/profile?tab=statistics');
    expect(profile.get('[role="tab"][aria-selected="true"]').text()).toBe('数据统计');
    expect(profile.get('.creator-dashboard').text()).toContain('文章阅读排行');
    await router.push({ name: 'Profile', query: { tab: 'articles' } });
    await flushPromises();
    expect(profile.get('[role="tab"][aria-selected="true"]').text()).toBe('我的文章');
    expect(profile.get('[aria-label="我的文章分页"]').exists()).toBe(true);
    await profile.get('button[aria-label="第 2 页"]').trigger('click');
    await flushPromises();
    expect(request.post).toHaveBeenLastCalledWith('/article/managedArticlePage', { pageNo: 2, pageSize: 10 }, expect.anything());
    await clickText(profile, 'button', '待审核');
    expect(request.post).toHaveBeenLastCalledWith('/article/managedArticlePage', { pageNo: 1, pageSize: 10 }, { params: { status: 1 } });
    await clickText(profile, 'button', '草稿');
    expect(request.post).toHaveBeenLastCalledWith('/article/userDraftArticlePage', { pageNo: 1, pageSize: 10 });
    expect(profile.get('[aria-label="书稿检查"]').attributes('href')).toBe('/creative/books/check');
});

it('hides view counts in drafts while keeping comments and published article views', async () => {
    request.post.mockResolvedValue({ list: [{ ...post, commentCount: 4 }], total: 1 });
    const profile = await openProfile('/profile?tab=articles');
    await clickText(profile, 'button', '已发布');
    expect(profile.get('.profile-articles [aria-label="14 次阅读"]').text()).toBe('14');

    await clickText(profile, 'button', '草稿');
    const drafts = profile.get('[aria-label="草稿列表"]');
    expect(drafts.find('[aria-label$="次阅读"]').exists()).toBe(false);
    expect(drafts.get('[aria-label="4 条评论"]').text()).toBe('4');
});

it('refreshes both the overview and managed articles after withdrawal, and leaves cancelled deletes alone', async () => {
    const profile = await openProfile('/profile?tab=articles');
    const command = async text => {
        await profile.get('button[aria-label="管理文章：我的作品"]').trigger('click');
        const button = [...document.querySelectorAll('button.ui-dropdown-item')].find(el => el.textContent === text);
        button.click();
        await flushPromises();
    };
    confirmAction.mockRejectedValueOnce('cancel');
    await command('删除');
    expect(request.delete).not.toHaveBeenCalled();
    confirmAction.mockResolvedValueOnce('confirm');
    request.post.mockResolvedValue({ list: [], total: 0 });
    await command('撤回');
    expect(request.post).toHaveBeenCalledWith('/article/unpublish', null, { params: { id: post.id } });
    expect(request.get.mock.calls.filter(([path]) => path === '/article/creator/dashboard')).toHaveLength(2);
    expect(profile.text()).toContain('暂无符合条件的文章');
    await clickText(profile, '[role="tab"]', '主页');
    expect(profile.text()).toContain('还没有发布作品');
});

it('loads favorites and history on demand and keeps articles usable when statistics fail', async () => {
    const baseGet = request.get.getMockImplementation();
    request.get.mockImplementation(async path => {
        if (path === '/article/creator/dashboard') throw new Error('offline');
        return baseGet(path);
    });
    const profile = await openProfile();
    expect(profile.get('[role="alert"]').text()).toBe('创作数据暂不可用');
    expect(profile.get('.profile-works').text()).toContain('我的作品');
    await clickText(profile, '[role="tab"]', '我的收藏');
    expect(request.post).toHaveBeenLastCalledWith('/article/userCollectPage', { pageNo: 1, pageSize: 15 });
    await clickText(profile, '[role="tab"]', '浏览历史');
    expect(profile.text()).toContain('暂无浏览历史');
    expect(router.currentRoute.value.query.tab).toBe('history');
});
