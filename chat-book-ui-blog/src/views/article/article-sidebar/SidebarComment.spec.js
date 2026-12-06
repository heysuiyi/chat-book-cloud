// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { getByArticleId, saveReview, flattenCommentChildren } from '../_domain/interaction.js';
import SidebarComment from './SidebarComment.vue';

vi.mock('../_domain/interaction.js', async importOriginal => ({
    ...await importOriginal(),
    getByArticleId: vi.fn(),
    saveReview: vi.fn()
}));
vi.mock('@/utils/http.js', () => ({ default: {}, checkLogin: () => true }));
enableAutoUnmount(afterEach);
beforeEach(() => vi.resetAllMocks());

const example = { id: 1, username: '小林', content: '正文', children: [{ id: 2, username: '小陈', content: '补充' }] };

it('offers retry, publishes a nested reply, and ignores Enter during IME composition', async () => {
    getByArticleId.mockRejectedValueOnce(new Error('offline')).mockResolvedValue([example]);
    saveReview.mockResolvedValue(null);
    const wrapper = mount(SidebarComment, { attachTo: document.body, props: { articleId: 24 } });
    await flushPromises();
    expect(wrapper.get('[role="alert"]').text()).toBe('评论加载失败');
    await wrapper.get('.ui-request-state button').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('2 条');
    expect(flattenCommentChildren(example.children, example.username)[0].replyToUser).toBe('小林');
    const threadToggle = wrapper.get('.thread-toggle');
    expect(threadToggle.attributes('aria-expanded')).toBe('false');
    expect(wrapper.get('.discussion-replies').isVisible()).toBe(false);
    await wrapper.get('.discussion-dock textarea').setValue('未发表的评论');
    await threadToggle.trigger('click');
    const replyButton = wrapper.get('.discussion-replies button');
    await replyButton.trigger('click');
    expect(wrapper.findAll('form')).toHaveLength(1);
    const replyForm = wrapper.get('.discussion-dock form');
    const input = replyForm.get('textarea');
    expect(document.activeElement).toBe(input.element);
    await input.setValue('  谢谢补充  ');
    await input.trigger('keydown', { key: 'Enter', isComposing: true });
    expect(saveReview).not.toHaveBeenCalled();
    await input.trigger('keydown', { key: 'Enter' });
    await flushPromises();
    expect(saveReview).toHaveBeenCalledExactlyOnceWith({ articleId: 24, parentId: 2, content: '谢谢补充' });
    expect(wrapper.text()).toContain('回复已发布');
    expect(wrapper.get('.discussion-dock textarea').element.value).toBe('未发表的评论');
    expect(threadToggle.attributes('aria-expanded')).toBe('true');
    expect(document.activeElement).toBe(replyButton.element);
});

it('keeps the comment draft when publication fails', async () => {
    getByArticleId.mockResolvedValue([]);
    saveReview.mockRejectedValue(new Error('网络暂不可用'));
    const wrapper = mount(SidebarComment, { props: { articleId: 24 } });
    const input = wrapper.get('textarea');
    await input.setValue('保留这段草稿');
    await wrapper.get('form').trigger('submit');
    await flushPromises();
    expect(wrapper.get('[role="alert"]').text()).toBe('网络暂不可用');
    expect(input.element.value).toBe('保留这段草稿');
});
