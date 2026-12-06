// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount, RouterLinkStub } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import ProfileFollowDialog from './ProfileFollowDialog.vue';
import { followUser, getFollowPage } from '../_domain/user.js';

vi.mock('../_domain/user.js', () => ({ followUser: vi.fn(), getFollowPage: vi.fn(), unfollowUser: vi.fn() }));
enableAutoUnmount(afterEach);
afterEach(() => vi.resetAllMocks());

const fan = { userId: 4, username: '访客', following: false };
const renderDialog = props => mount(ProfileFollowDialog, {
    props,
    global: {
        stubs: {
            UiOverlay: { template: '<div><slot /></div>' },
            RouterLink: RouterLinkStub
        }
    }
});

it('ignores a late response from the previous tab', async () => {
    let resolveFollowing;
    getFollowPage.mockImplementationOnce(() => new Promise(resolve => { resolveFollowing = resolve; }));
    getFollowPage.mockResolvedValueOnce({ items: [fan], nextCursor: null });
    const wrapper = renderDialog({ modelValue: true, active: 'following' });

    await wrapper.setProps({ active: 'fans' });
    await flushPromises();
    resolveFollowing({ items: [{ userId: 8, username: '我的关注', following: true }], nextCursor: null });
    await flushPromises();

    expect(getFollowPage.mock.calls).toEqual([[false, '', null], [true, '', null]]);
    expect(wrapper.get('.follow-dialog__list').text()).toContain('访客');
    expect(wrapper.get('.follow-dialog__list').text()).not.toContain('我的关注');
});

it('appends the next page and refreshes the list after following a fan', async () => {
    getFollowPage
        .mockResolvedValueOnce({ items: [fan], nextCursor: 30 })
        .mockResolvedValueOnce({ items: [{ userId: 5, username: '另一位访客', following: true }], nextCursor: null })
        .mockResolvedValueOnce({ items: [{ ...fan, following: true }], nextCursor: null });
    followUser.mockResolvedValueOnce('关注成功');
    const wrapper = renderDialog({ modelValue: true, active: 'fans' });
    await flushPromises();
    await wrapper.get('.follow-dialog__more').trigger('click');
    await flushPromises();
    expect(wrapper.findAll('.follow-dialog__row')).toHaveLength(2);
    expect(getFollowPage).toHaveBeenLastCalledWith(true, '', 30);

    await wrapper.get('button[aria-label="关注 访客"]').trigger('click');
    await flushPromises();

    expect(followUser).toHaveBeenCalledWith(4);
    expect(wrapper.emitted('changed')).toHaveLength(1);
    expect(getFollowPage).toHaveBeenLastCalledWith(true, '', null);
    expect(wrapper.get('button[aria-label="取消关注 访客"]').text()).toBe('取消关注');
});
