// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { RouterView } from 'vue-router';
import router from '@/router/index.js';
import { resolveLoginReturn } from '@/router/login-return.js';
import { login, loginByEmailCode, oauthLogin, signUp } from './_domain/user.js';

vi.mock('@/layouts/BlogLayout.vue', () => ({ default: { template: '<router-view />' } }));
vi.mock('@/views/home/Home.vue', () => ({ default: { template: '<main>首页</main>' } }));
vi.mock('@/views/user/UserHistory.vue', () => ({ default: { template: '<main>浏览历史</main>' } }));
vi.mock('@/utils/feedback.js', () => ({ notify: { success: vi.fn(), warning: vi.fn(), error: vi.fn() } }));
vi.mock('./_domain/user.js', () => ({
    login: vi.fn(),
    loginByEmailCode: vi.fn(),
    signUp: vi.fn(),
    captcha: vi.fn(),
    oauthLogin: vi.fn()
}));

const tokens = { accessToken: 'test-access', refreshToken: 'test-refresh' };
const destination = '/history?source=article#recent';

enableAutoUnmount(afterEach);
beforeEach(async () => {
    localStorage.clear();
    sessionStorage.clear();
    vi.clearAllMocks();
    vi.stubGlobal('scrollTo', vi.fn());
    await router.replace('/');
});
afterEach(() => vi.unstubAllGlobals());

async function visit(path) {
    await router.push(path);
    return mount(RouterView, { global: { plugins: [router] } });
}

it.each([
    ['密码', login],
    ['邮箱验证码', loginByEmailCode],
    ['注册', signUp]
])('%s流程成功后返回原页面，并保留查询参数和锚点', async (method, request) => {
    request.mockResolvedValueOnce(tokens);
    const wrapper = await visit(destination);
    expect(router.currentRoute.value.query.next).toBe(destination);

    if (method === '注册') await wrapper.get('.c-auth-layout__overlay-panel--right button').trigger('click');
    if (method === '邮箱验证码') await wrapper.get('.c-auth-action-link').trigger('click');
    const form = wrapper.get(method === '注册' ? '.c-auth-layout__form--sign-up form' : '.c-auth-layout__form--sign-in form');
    const code = form.find('input[placeholder="验证码"]');
    if (code.exists()) await code.setValue('123456');
    await form.trigger('submit');
    await flushPromises();

    expect(request).toHaveBeenCalledOnce();
    expect(localStorage.getItem('token')).toBe(tokens.accessToken);
    expect(router.currentRoute.value.fullPath).toBe(destination);
});

it('Google 登录跳转前保存目标，回调成功后恢复原页面并清除回调参数', async () => {
    const wrapper = await visit(destination);
    await wrapper.get('.c-auth-layout__form--sign-in [data-tooltip="Google 登录"] a').trigger('click');
    expect(oauthLogin).toHaveBeenCalledWith('google');
    wrapper.unmount();
    await visit({ name: 'Login', query: tokens });
    await flushPromises();
    expect(router.currentRoute.value.fullPath).toBe(destination);
    expect(localStorage.getItem('refreshToken')).toBe(tokens.refreshToken);
    expect(sessionStorage.length).toBe(0);
});

it('直接访问登录页时回到首页', async () => {
    login.mockResolvedValueOnce(tokens);
    const wrapper = await visit('/login');
    await wrapper.get('.c-auth-layout__form--sign-in form').trigger('submit');
    await flushPromises();
    expect(router.currentRoute.value.fullPath).toBe('/');
});

it.each([
    'https://other.example/', '//other.example/', '/\\other.example/',
    '/%2fother.example/', '/a/..//other.example/', '/LOGIN/', ['/history'], '/%E0'
])('拒绝不安全或无效的返回目标 %s', (next) => {
    expect(resolveLoginReturn(router, next)).toBe('/');
});
