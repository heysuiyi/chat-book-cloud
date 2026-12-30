// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { createMemoryHistory, createRouter } from 'vue-router';
import { afterEach, expect, it, vi } from 'vitest';
import { getUnreadCount } from '@/views/chat/_domain/chat.js';
import WorkspaceNavigation from './WorkspaceNavigation.vue';

const transport = vi.hoisted(() => ({ listeners: new Map(), close: vi.fn() }));
vi.mock('@/views/chat/_domain/chat.js', () => ({ getUnreadCount: vi.fn() }));
vi.mock('@/views/user/_domain/user.js', () => ({ getUserBySelf: vi.fn().mockResolvedValue({}) }));
vi.mock('@/utils/token.js', () => ({ getAccessToken: () => 'test-token', logoutAndRevoke: vi.fn() }));
vi.mock('@/utils/websocket.js', () => ({
    formatWsUrl: () => 'ws://localhost',
    default: class {
        onOpen() {}
        on(type, handler) { transport.listeners.set(type, handler); }
        connect() {}
        close() { transport.close(); }
    }
}));

enableAutoUnmount(afterEach);
afterEach(() => vi.unstubAllGlobals());

function createNavigationRouter() {
    const component = { template: '<div />' };
    return createRouter({
        history: createMemoryHistory(),
        routes: [
            { name: 'Home', path: '/', component, meta: { section: 'articles' } },
            { name: 'CategoryArticles', path: '/c/:slug', component },
            { name: 'Drafts', path: '/creative/drafts', component },
            { name: 'Message', path: '/message', component },
            { name: 'Chat', path: '/chat', component, meta: { section: 'chat' } },
            { name: 'UserSearch', path: '/chat/people', component },
            { name: 'AgentStudio', path: '/creative/agent/:sessionId?', component, meta: { section: 'agent' } },
            { name: 'AgentModels', path: '/creative/models', component, meta: { section: 'agent', hideSectionPanel: true } },
            { name: 'Profile', path: '/profile', component, meta: { section: 'account' } }
        ]
    });
}

it('updates the chat dot from unread counts inside and outside the chat section', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const router = createNavigationRouter();
    await router.push({ name: 'Home' });
    getUnreadCount.mockResolvedValue(0);
    const wrapper = mount(WorkspaceNavigation, { global: { plugins: [router] } });
    const chat = wrapper.get('a[aria-label="聊天"]');
    await flushPromises();
    expect(chat.find('.rail-unread-dot').exists()).toBe(false);

    getUnreadCount.mockResolvedValue(2);
    transport.listeners.get('CHAT')();
    await flushPromises();
    expect(chat.find('.rail-unread-dot').exists()).toBe(true);
    expect(chat.attributes('aria-describedby')).toBe('workspace-chat-unread');

    await router.push({ name: 'Chat' });
    await flushPromises();
    expect(transport.close).toHaveBeenCalledOnce();
    expect(chat.attributes('aria-current')).toBe('location');
    expect(chat.find('.rail-unread-dot').exists()).toBe(true);

    getUnreadCount.mockResolvedValue(0);
    await wrapper.vm.refreshChatUnread();
    expect(chat.find('.rail-unread-dot').exists()).toBe(false);
    expect(chat.attributes('aria-describedby')).toBeUndefined();
});

it.each([false, true])('opens a new AI conversation from the home action (compact %s)', async compact => {
    vi.stubGlobal('matchMedia', () => ({ matches: compact, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const router = createNavigationRouter();
    await router.push({ name: 'Home' });
    const wrapper = mount(WorkspaceNavigation, { attachTo: document.body, global: { plugins: [router] } });
    if (compact) await wrapper.get('[aria-label="展开更多菜单"]').trigger('click');

    const create = wrapper.get('.section-home-create');
    expect(create.text()).toBe('AI 共创');
    await create.trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.fullPath).toBe('/creative/agent');
    const sessions = wrapper.get('#workspace-agent-sessions');
    if (compact) {
        expect(sessions.isVisible()).toBe(false);
        await wrapper.get('[aria-label="展开更多菜单"]').trigger('click');
    }
    expect(sessions.isVisible()).toBe(true);
});

it('turns session navigation into a dismissible drawer while writing on a narrow desktop', async () => {
    vi.stubGlobal('matchMedia', query => ({ matches: query.includes('964px'), addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const router = createNavigationRouter();
    await router.push('/creative/agent/41');
    const wrapper = mount(WorkspaceNavigation, { attachTo: document.body, global: { plugins: [router] } });
    const sessions = wrapper.get('#workspace-agent-sessions');
    expect(sessions.isVisible()).toBe(true);
    await wrapper.setProps({ canvasVisible: true });
    expect(sessions.isVisible()).toBe(false);
    const toggle = wrapper.get('[aria-label="展开二级导航"]');
    await toggle.trigger('click');
    expect(sessions.isVisible()).toBe(true);
    await wrapper.get('[aria-label="关闭会话侧栏"]').trigger('click');
    expect(document.activeElement).toBe(toggle.element);
    await wrapper.setProps({ canvasVisible: false });
    expect(sessions.isVisible()).toBe(true);
    expect(wrapper.find('.section-heading [aria-label="模型设置"]').exists()).toBe(false);
    await wrapper.get('[aria-label="账户菜单"]').trigger('click');
    document.querySelector('.ui-dropdown-item[aria-label="模型设置"]').click();
    await flushPromises();
    expect(router.currentRoute.value.fullPath).toBe('/creative/models?sessionId=41');
    expect(sessions.isVisible()).toBe(false);
});

it.each([false, true])('opens the profile only through the bottom account menu (compact %s)', async compact => {
    vi.stubGlobal('matchMedia', () => ({ matches: compact, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const router = createNavigationRouter();
    await router.push({ name: 'Home' });
    const wrapper = mount(WorkspaceNavigation, { attachTo: document.body, global: { plugins: [router] } });
    await flushPromises();
    expect(wrapper.findAll('.rail-links a').map(link => link.attributes('aria-label')))
        .toEqual(['首页', '聊天', 'AI 共创']);
    if (compact) await wrapper.get('[aria-label="展开更多菜单"]').trigger('click');
    await wrapper.get('.rail-bottom [aria-label="账户菜单"]').trigger('click');
    const items = [...document.querySelectorAll('.ui-dropdown-item')];
    expect(items.map(item => item.textContent)).toEqual(['我的主页', '退出登录']);
    items[0].click();
    await flushPromises();
    expect(router.currentRoute.value.name).toBe('Profile');
    expect(wrapper.get('[aria-label="账户菜单"]').classes()).toContain('is-selected');
    expect(wrapper.get('#workspace-section-nav').isVisible()).toBe(false);
});

it('moves search and account controls into the mobile menu when the viewport narrows', async () => {
    const addEventListener = vi.fn();
    vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener, removeEventListener: vi.fn() }));
    const router = createNavigationRouter();
    await router.push({ name: 'Profile' });
    const wrapper = mount(WorkspaceNavigation, { attachTo: document.body, global: { plugins: [router] } });
    const resizeNavigation = addEventListener.mock.calls[0][1];
    const utilityArea = wrapper.get('#workspace-menu-utilities');
    const search = '[aria-label="全站搜索"]';
    expect(wrapper.get('.workspace-rail').find(search).exists()).toBe(true);

    resizeNavigation({ matches: true });
    await flushPromises();
    expect(wrapper.get('.workspace-rail').find(search).exists()).toBe(false);
    expect(utilityArea.find('[aria-label="账户菜单"]').exists()).toBe(true);
    const toggle = wrapper.get('[aria-controls="workspace-section-nav"]');
    await toggle.trigger('click');
    expect(toggle.attributes('aria-expanded')).toBe('true');
    expect(document.activeElement).toBe(utilityArea.get(search).element);

    await utilityArea.get(search).trigger('keydown', { key: 'Escape' });
    expect(toggle.attributes('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(toggle.element);

    resizeNavigation({ matches: false });
    await flushPromises();
    expect(wrapper.get('.workspace-rail').find(search).exists()).toBe(true);
    expect(utilityArea.find(search).exists()).toBe(false);
});

it('opens the shared article search and submits a trimmed keyword to the home route', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const router = createNavigationRouter();
    await router.push({ name: 'Profile' });
    const wrapper = mount(WorkspaceNavigation, {
        global: {
            plugins: [router],
            stubs: { UiOverlay: { props: ['modelValue'], template: '<div v-if="modelValue"><slot /></div>' } }
        }
    });

    await wrapper.get('[aria-label="全站搜索"]').trigger('click');
    const form = wrapper.get('form[aria-label="全站文章搜索"]');
    const input = form.get('input[type="search"]');
    expect(input.attributes('autofocus')).toBeDefined();
    await input.setValue('  ');
    await form.trigger('submit');
    expect(router.currentRoute.value.name).toBe('Profile');
    expect(wrapper.find('form[aria-label="全站文章搜索"]').exists()).toBe(true);

    await input.setValue('  Redis  ');
    await form.trigger('submit');
    await flushPromises();
    expect(router.currentRoute.value).toMatchObject({ name: 'Home', query: { q: 'Redis' } });
    expect(wrapper.find('form[aria-label="全站文章搜索"]').exists()).toBe(false);
});
