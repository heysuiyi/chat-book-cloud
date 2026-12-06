// @vitest-environment jsdom

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { getNotifications } from '@/views/article/_domain/interaction.js';
import { getArticleModerationNotices } from '@/views/article/_domain/article.js';
import { followUser, getFollowNotifications, unfollowUser } from '@/views/user/_domain/user.js';
import Message from './Message.vue';

vi.mock('@/views/article/_domain/interaction.js', () => ({ getNotifications: vi.fn() }));
vi.mock('@/views/article/_domain/article.js', () => ({ getArticleModerationNotices: vi.fn() }));
vi.mock('@/views/user/_domain/user.js', () => ({
    followUser: vi.fn(), getFollowNotifications: vi.fn(), unfollowUser: vi.fn()
}));

enableAutoUnmount(afterEach);
beforeEach(() => getArticleModerationNotices.mockResolvedValue([]));
afterEach(() => vi.resetAllMocks());

const notice = (id, actionType) => ({ id, actionType, createTime: `2026-12-06T11:0${id}:00` });

async function openNotifications() {
    const wrapper = mount(Message, {
        attachTo: document.body,
        global: { stubs: { MessageCard: { props: ['message'], template: '<li>{{ message.actionType }}</li>' } } }
    });
    await flushPromises();
    return wrapper;
}

const activePanel = wrapper => {
    const panelId = wrapper.get('[role="tab"][aria-selected="true"]').attributes('aria-controls');
    return wrapper.get(`[id="${panelId}"]`);
};

it('shows the governance reason in notifications and in the moderation tab', async () => {
    getNotifications.mockResolvedValue([]);
    getFollowNotifications.mockResolvedValue([]);
    getArticleModerationNotices.mockResolvedValue([{
        ...notice(1, 'ARTICLE_SUSPENDED'), articleTitle: '测试文章', reason: '含未披露的推广内容'
    }]);
    const wrapper = mount(Message, {
        attachTo: document.body,
        global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } }
    });
    await flushPromises();
    expect(activePanel(wrapper).text()).toContain('含未披露的推广内容');
    await wrapper.findAll('[role="tab"]').find(tab => tab.text() === '内容治理').trigger('click');
    expect(activePanel(wrapper).text()).toContain('测试文章');
    expect(activePanel(wrapper).text()).toContain('查看内容管理');
});

it('shows all notifications newest first and filters every category without reloading', async () => {
    getNotifications.mockResolvedValue([notice(1, 'BROWSE'), notice(3, 'COLLECT'), notice(4, 'PRAISE'), notice(7, 'COMMENT')]);
    getFollowNotifications.mockResolvedValue([notice(2, 'FOLLOW'), notice(6, 'MUTUAL_FOLLOW')]);
    const wrapper = await openNotifications();
    const types = () => activePanel(wrapper).findAll('li').map(row => row.text());
    expect(types()).toEqual(['COMMENT', 'MUTUAL_FOLLOW', 'PRAISE', 'COLLECT', 'FOLLOW', 'BROWSE']);

    const tabs = wrapper.findAll('[role="tab"]');
    for (const [index, expected] of [['COMMENT'], ['PRAISE'], ['COLLECT'], ['MUTUAL_FOLLOW', 'FOLLOW'], ['BROWSE']].entries()) {
        await tabs[index + 1].trigger('click');
        expect(types()).toEqual(expected);
    }
    await tabs.at(-1).trigger('keydown', { key: 'Home' });
    expect(document.activeElement).toBe(tabs[0].element);
    expect(getNotifications).toHaveBeenCalledTimes(1);
    expect(getFollowNotifications).toHaveBeenCalledTimes(1);
});

it('shows a source failure in the affected tabs and allows retrying', async () => {
    getNotifications.mockResolvedValue([notice(1, 'BROWSE')]);
    getFollowNotifications.mockRejectedValueOnce(new Error('Unavailable')).mockResolvedValueOnce([]);
    const wrapper = await openNotifications();
    expect(activePanel(wrapper).get('[role="alert"]').text()).toBe('部分通知加载失败');

    const tabs = wrapper.findAll('[role="tab"]');
    await tabs[1].trigger('click');
    expect(activePanel(wrapper).text()).toBe('暂无评论通知');
    await tabs[4].trigger('click');
    expect(activePanel(wrapper).get('[role="alert"]').text()).toBe('通知加载失败');
    await activePanel(wrapper).get('button').trigger('click');
    await flushPromises();
    expect(activePanel(wrapper).text()).toBe('暂无关注通知');
});

it('updates all cards for a sender after following and keeps the state when an unfollow fails', async () => {
    getNotifications.mockResolvedValue([notice(1, 'COMMENT')]);
    getFollowNotifications.mockResolvedValue([
        { ...notice(2, 'FOLLOW'), senderId: 7, senderName: '读者甲', following: false },
        { ...notice(3, 'MUTUAL_FOLLOW'), senderId: 7, senderName: '读者甲', following: false },
        { ...notice(4, 'FOLLOW'), senderId: 8, senderName: '读者乙', following: true }
    ]);
    let completeFollow;
    followUser.mockImplementationOnce(() => new Promise(resolve => { completeFollow = resolve; }));
    unfollowUser.mockRejectedValueOnce(new Error('Unavailable')).mockResolvedValueOnce('已取消关注');
    const wrapper = mount(Message, {
        attachTo: document.body,
        global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } }
    });
    await flushPromises();
    const actions = label => activePanel(wrapper).findAll(`button[aria-label="${label}"]`);
    expect(actions('取关 读者乙')).toHaveLength(1);
    expect(activePanel(wrapper).findAll('button')).toHaveLength(3);

    await actions('关注 读者甲')[0].trigger('click');
    expect(actions('关注 读者甲').every(button => button.element.disabled)).toBe(true);
    expect(followUser).toHaveBeenCalledExactlyOnceWith(7);
    completeFollow('关注成功');
    await flushPromises();
    expect(actions('取关 读者甲')).toHaveLength(2);

    await wrapper.findAll('[role="tab"]')[4].trigger('click');
    await actions('取关 读者甲')[0].trigger('click');
    await flushPromises();
    expect(actions('取关 读者甲')).toHaveLength(2);
    expect(activePanel(wrapper).get('[role="alert"]').text()).toBe('关注状态更新失败，请重试');
    await actions('取关 读者甲')[0].trigger('click');
    await flushPromises();
    expect(actions('关注 读者甲')).toHaveLength(2);
    expect(unfollowUser).toHaveBeenLastCalledWith(7);
});
