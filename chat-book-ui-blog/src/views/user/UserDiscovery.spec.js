/**
 * @vitest-environment jsdom
 */
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { createMemoryHistory, createRouter, RouterView } from 'vue-router';
import { ref } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import UserSearch from './UserSearch.vue';
import PublicProfile from './PublicProfile.vue';
import Message from '@/views/chat/Message.vue';
import appRouter from '@/router/index.js';
import { searchUsers, followUser, getFriendRelation, getUserBySelf } from './_domain/user.js';

const sendFriendMessage = vi.hoisted(() => vi.fn());

vi.mock('@/utils/http.js', () => ({ checkLogin: () => true }));
vi.mock('@/utils/token.js', () => ({ getAccessToken: () => 'test-token' }));
vi.mock('@/utils/feedback.js', () => ({ notify: { success: vi.fn() } }));
vi.mock('@/views/home/Home.vue', () => ({ default: { template: '<div />' } }));
vi.mock('@/views/chat/Chat/_hooks/useChatLogic.js', () => ({
    useChatLogic: () => {
        const friend = { userId: 5, username: '小陈' };
        const selectedFriend = ref(null);
        return {
            friends: ref([friend]), selectedFriend, messageList: ref(null), newMessage: ref(''),
            messages: ref([{ id: 1, sender: 'self', content: '你好', sentTime: '2026-12-03T21:14:00' }]),
            selectFriend: () => { selectedFriend.value = friend; },
            connected: ref(true), sendMessage: sendFriendMessage,
            awayFromLatest: ref(false), jumpToLatest: vi.fn(),
            initChat: vi.fn(), destroyChat: vi.fn()
        };
    }
}));
vi.mock('@/views/article/_domain/article.js', () => ({
    getAuthorActivity: vi.fn().mockResolvedValue({ dailyArticles: [{ date: '2026-12-01', articleCount: 0 }] }),
    getAuthorArticlePage: vi.fn().mockResolvedValue({ list: [], total: 0 }),
    getArticleModerationNotices: vi.fn().mockResolvedValue([])
}));
vi.mock('@/views/article/_domain/interaction.js', () => ({
    getNotifications: vi.fn().mockResolvedValue([])
}));
vi.mock('./_domain/user.js', () => {
    const profile = { userId: 14, username: '林间', profile: '你好' };
    return {
        getUserBySelf: vi.fn().mockResolvedValue({ id: 14, userId: 5 }),
        getPublicProfile: vi.fn().mockResolvedValue(profile),
        searchUsers: vi.fn().mockResolvedValue({ users: [profile], hasMore: false }),
        getFriendRelation: vi.fn().mockResolvedValueOnce(-2).mockResolvedValue(1),
        followUser: vi.fn().mockResolvedValue('恭喜成为好友'),
        unfollowUser: vi.fn(),
        getFollowNotifications: vi.fn().mockResolvedValue([
            { id: 2, senderId: 14, senderName: '林间', actionType: 'FOLLOW', createTime: '2026-11-14 08:30:00' }
        ])
    };
});

enableAutoUnmount(afterEach);

it.each([false, true])('查找、查看资料和返回只切换聊天内容区域（窄屏：%s）', async (compact) => {
    sendFriendMessage.mockClear();
    const photo = compact ? undefined : '/my-avatar.png';
    getUserBySelf.mockResolvedValueOnce({ id: 14, userId: 5, username: 'chat_test', photo });
    vi.stubGlobal('matchMedia', () => ({ matches: compact, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    vi.stubGlobal('scrollTo', vi.fn());
    localStorage.setItem('token', 'test-token');
    try {
        await appRouter.push('/');
        const wrapper = mount(RouterView, { attachTo: document.body, global: { plugins: [appRouter] } });
        await flushPromises();
        expect(document.querySelector('a[href="/chat/people"]')).toBeNull();

        await wrapper.get('a[aria-label="聊天"]').trigger('click');
        const launcherSelector = '#workspace-section-nav .section-heading a[aria-label="查找用户"][href="/chat/people"]';
        await vi.waitFor(() => expect(wrapper.get(launcherSelector).isVisible()).toBe(true));
        expect(wrapper.get('#workspace-section-nav .section-heading h2').text()).toBe('会话列表');
        expect(wrapper.get(launcherSelector).text()).toBe('');
        const list = wrapper.get('#workspace-chat-conversations');
        await list.get('li button').trigger('click');
        const draft = wrapper.get('.chat-thread textarea');
        await draft.setValue('还没发出的消息');
        if (compact) await wrapper.get('button[aria-label="展开更多菜单"]').trigger('click');
        await wrapper.get(launcherSelector).trigger('click');

        const discovery = await vi.waitFor(() => wrapper.get('.chat-discovery-pane'));
        expect(discovery.get('h1').text()).toBe('查找用户');
        expect(wrapper.get('#workspace-chat-conversations').element).toBe(list.element);
        expect(list.isVisible()).toBe(!compact);
        expect(wrapper.get('.chat-thread').isVisible()).toBe(false);
        await discovery.get('input').setValue('林');
        await discovery.get('form').trigger('submit');
        const result = await vi.waitFor(() => discovery.get('a[href="/chat/people/14?q=%E6%9E%97"]'));
        await result.trigger('click');
        await vi.waitFor(() => expect(discovery.get('h1').text()).toBe('林间'));
        expect(wrapper.get('#workspace-chat-conversations').element).toBe(list.element);
        await discovery.get('a[href="/chat/people?q=%E6%9E%97"]').trigger('click');
        await vi.waitFor(() => expect(discovery.get('input').element.value).toBe('林'));
        await discovery.get('.people-header a[href="/chat"]').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('.chat-thread').isVisible()).toBe(true));
        expect(wrapper.get('.chat-thread h1').text()).toBe('小陈');
        expect(wrapper.get('.chat-thread textarea').element.value).toBe('还没发出的消息');
        const ownAvatar = wrapper.get('.thread-message--self .message-avatar');
        const accountAvatar = wrapper.get('button[aria-label="账户菜单"] .ui-avatar');
        if (photo) {
            expect(ownAvatar.get('img').attributes('src')).toBe(photo);
            expect(accountAvatar.get('img').attributes('src')).toBe(photo);
        } else {
            expect(ownAvatar.text()).toBe('c');
            expect(accountAvatar.text()).toBe('c');
        }
        const composer = wrapper.get('.chat-thread .message-composer');
        expect(composer.find('[aria-label="模型和思考强度"]').exists()).toBe(false);
        expect(composer.text()).not.toContain('Shift + Enter');
        await composer.get('button[aria-label="发送"]').trigger('click');
        expect(sendFriendMessage).toHaveBeenCalledExactlyOnceWith();
    } finally {
        localStorage.removeItem('token');
        vi.unstubAllGlobals();
    }
});

it('查找无文章的用户，并通过关注通知访问主页回关', async () => {
    const router = createRouter({
        history: createMemoryHistory(),
        routes: [
            { path: '/', name: 'Home', component: { template: '<div />' } },
            { path: '/chat', name: 'Chat', component: { template: '<div />' } },
            { path: '/chat/people', name: 'UserSearch', component: UserSearch },
            { path: '/chat/people/:userId', name: 'ChatPublicProfile', component: PublicProfile },
            { path: '/people/:userId', name: 'PublicProfile', component: PublicProfile },
            { path: '/message', component: Message }
        ]
    });
    await router.push('/chat/people?q=林');
    searchUsers.mockClear();
    getFriendRelation.mockReset().mockResolvedValueOnce(-2).mockResolvedValue(1);
    const wrapper = mount(RouterView, { global: { plugins: [router] } });
    await flushPromises();

    expect(searchUsers).toHaveBeenCalledWith('林', 1);
    expect(wrapper.get('a[href="/chat"]').text()).toBe('返回聊天');
    expect(wrapper.get('.people-result').text()).toContain('林间');

    await router.push('/message');
    await flushPromises();
    expect(wrapper.get('.follow-notice').text()).toContain('关注了你');
    await wrapper.get('.follow-notice a').trigger('click');
    await flushPromises();

    expect(wrapper.get('h1').text()).toBe('林间');
    expect(wrapper.text()).toContain('暂无公开文章');
    const follow = wrapper.get('.public-profile button');
    expect(follow.text()).toBe('回关');
    await follow.trigger('click');
    await flushPromises();

    expect(followUser).toHaveBeenCalledWith(14);
    expect(getFriendRelation).toHaveBeenCalledTimes(2);
    expect(follow.text()).toContain('已互关');
});
