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

it('updates the chat dot from unread counts inside and outside the chat section', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const component = { template: '<div />' };
    const router = createRouter({
        history: createMemoryHistory(),
        routes: [
            { name: 'Home', path: '/', component },
            { name: 'Chat', path: '/chat', component, meta: { section: 'chat' } },
            { name: 'UserSearch', path: '/chat/people', component },
            { name: 'CreativeHome', path: '/creative', component },
            { name: 'AgentStudio', path: '/agent', component }
        ]
    });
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
    expect(chat.find('.rail-unread-dot').exists()).toBe(true);

    getUnreadCount.mockResolvedValue(0);
    await wrapper.vm.refreshChatUnread();
    expect(chat.find('.rail-unread-dot').exists()).toBe(false);
    expect(chat.attributes('aria-describedby')).toBeUndefined();
});
