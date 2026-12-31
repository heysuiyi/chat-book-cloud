// @vitest-environment jsdom
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { getByArticleId, retryReading, saveReview, flattenCommentChildren } from '../_domain/interaction.js';
import SidebarComment from './SidebarComment.vue';

vi.mock('../_domain/interaction.js', async importOriginal => ({
    ...await importOriginal(),
    getByArticleId: vi.fn(),
    saveReview: vi.fn(),
    retryReading: vi.fn()
}));
vi.mock('@/utils/http.js', () => ({ default: {}, checkLogin: () => true }));
enableAutoUnmount(afterEach);
beforeEach(() => vi.resetAllMocks());

const example = { id: 1, username: '小林', content: '正文', children: [{ id: 2, username: '小陈', content: '补充' }] };

it('keeps parent names, explicit references and stable time order without changing the tree', () => {
    const children = [{ id: 1, username: 'A', createTime: 3, children: [
        { id: 2, createTime: 1 }, { id: 3, createTime: 1, replyToUser: 'C' }
    ] }, { id: 4, createTime: 2 }];
    const replies = flattenCommentChildren(children, 'B');
    expect(replies.map(({ id, replyToUser }) => [id, replyToUser])).toEqual([[2, 'A'], [3, 'C'], [4, 'B'], [1, 'B']]);
    expect(replies[3]).not.toHaveProperty('children');
    expect(children[0].children[0]).not.toHaveProperty('replyToUser');
});

it('can flatten a long chain without exhausting the call stack', () => {
    let chain = [];
    for (let id = 10000; id; id--) chain = [{ id, username: String(id), createTime: id, children: chain }];
    expect(flattenCommentChildren(chain, 'root').at(-1)).toMatchObject({ id: 10000, replyToUser: '9999' });
});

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
    expect(wrapper.findAll('.discussion-replies li')).toHaveLength(0);
    await wrapper.get('.discussion-dock textarea').setValue('未发表的评论');
    await threadToggle.trigger('click');
    const replyButton = wrapper.get('.discussion-replies button');
    await replyButton.trigger('click');
    expect(wrapper.findAll('form')).toHaveLength(1);
    const replyForm = wrapper.get('.discussion-dock form');
    const input = replyForm.get('textarea');
    expect(document.activeElement).toBe(input.element);
    expect(replyForm.text()).not.toContain('Shift+Enter');
    await input.setValue('  谢谢补充  ');
    await input.trigger('keydown', { key: 'Enter', isComposing: true });
    await input.trigger('keydown', { key: 'Enter', shiftKey: true });
    expect(saveReview).not.toHaveBeenCalled();
    await input.trigger('keydown', { key: 'Enter' });
    await flushPromises();
    expect(saveReview).toHaveBeenCalledExactlyOnceWith({ articleId: 24, parentId: 2, content: '谢谢补充' });
    expect(wrapper.get('.discussion-dock').text()).not.toContain('已发布');
    expect(wrapper.get('.discussion-dock textarea').element.value).toBe('未发表的评论');
    expect(threadToggle.attributes('aria-expanded')).toBe('true');
    expect(document.activeElement).toBe(replyButton.element);
});

it('sends a structured mention only after selection in the current composer', async () => {
    getByArticleId.mockResolvedValue([example]);
    saveReview.mockResolvedValue(null);
    const wrapper = mount(SidebarComment, { props: { articleId: 24 } });
    await flushPromises();
    await wrapper.get('textarea').setValue('引用 `@AI`');
    await wrapper.get('form').trigger('submit');
    await flushPromises();
    expect(saveReview).toHaveBeenLastCalledWith({ articleId: 24, parentId: 0, content: '引用 `@AI`' });

    await wrapper.get('.thread-toggle').trigger('click');
    await wrapper.get('.discussion-replies button').trigger('click');
    expect(wrapper.find('.mention-suggestion').exists()).toBe(false);
    await wrapper.get('textarea').setValue('@');
    expect(wrapper.get('.mention-suggestion').text()).toContain('提问和 AI 回答将在评论区公开');
    await wrapper.get('textarea').trigger('keydown', { key: 'Escape' });
    expect(wrapper.find('.mention-suggestion').exists()).toBe(false);

    await wrapper.get('textarea').setValue('@AI');
    await wrapper.get('.mention-suggestion').trigger('click');
    expect(wrapper.get('.composer-field > .mention-text').text()).toBe('@AI');
    expect(wrapper.get('textarea').element.value).toBe('');
    await wrapper.get('textarea').setValue('可以解释这一段吗？');
    await wrapper.get('form').trigger('submit');
    await flushPromises();
    expect(saveReview).toHaveBeenLastCalledWith({
        articleId: 24, parentId: 2, content: '可以解释这一段吗？', mention: 'AI'
    });
    expect(wrapper.find('.composer-field > .mention-text').exists()).toBe(false);
});

it('sends an unselected @AI as text and allows removing a selected mention', async () => {
    getByArticleId.mockResolvedValue([]);
    saveReview.mockResolvedValue(null);
    const wrapper = mount(SidebarComment, { attachTo: document.body, props: { articleId: 24 } });
    const input = wrapper.get('textarea');
    const hint = wrapper.get('.composer-assist');
    expect(input.attributes('aria-describedby')).toBe(hint.attributes('id'));
    expect(hint.text()).toContain('输入 @ 可选择 AI 阅读助手');
    await input.setValue('@AI');
    await input.trigger('keydown', { key: 'Enter' });
    await flushPromises();
    expect(saveReview).toHaveBeenLastCalledWith({ articleId: 24, parentId: 0, content: '@AI' });

    await input.setValue('＠');
    await input.trigger('keydown', { key: 'ArrowDown' });
    expect(document.activeElement).toBe(wrapper.get('.mention-suggestion').element);
    await wrapper.get('.mention-suggestion').trigger('click');
    expect(hint.text()).toContain('提问和 AI 回答将在评论区公开 · 最多 2000 字');
    expect(input.attributes('maxlength')).toBe('2000');
    expect(document.activeElement).toBe(input.element);
    await input.trigger('keydown', { key: 'Backspace' });
    expect(wrapper.find('.composer-field > .mention-text').exists()).toBe(false);
    expect(hint.text()).toContain('输入 @ 可选择 AI 阅读助手');
    expect(input.attributes('maxlength')).toBeUndefined();
    await input.setValue('继续讨论');
    await wrapper.get('form').trigger('submit');
    await flushPromises();
    expect(saveReview).toHaveBeenLastCalledWith({ articleId: 24, parentId: 0, content: '继续讨论' });
});

it('retries the original comment and exposes the returned citation', async () => {
    const source = { paragraph: 2, quote: '按清单核对。' };
    getByArticleId.mockResolvedValueOnce([{ ...example, aiStatus: 'FAILED', aiRetryable: true }])
        .mockResolvedValue([{ ...example, aiStatus: 'COMPLETED', children: [
            ...example.children, { id: 3, ai: true, username: 'AI 阅读助手', content: '按清单检查。', citations: [source] }
        ] }]);
    retryReading.mockResolvedValue(null);
    const locateCitation = vi.fn(() => true);
    const wrapper = mount(SidebarComment, { props: { articleId: 24, locateCitation } });
    await flushPromises();
    expect(wrapper.get('.entry-text .mention-text').text()).toBe('@AI');
    const retry = wrapper.findAll('button').find(button => button.text() === '重试 AI 回答');
    await retry.trigger('click');
    await flushPromises();
    expect(retryReading).toHaveBeenCalledExactlyOnceWith(1);
    expect(saveReview).not.toHaveBeenCalled();
    await wrapper.get('.thread-toggle').trigger('click');
    await wrapper.get('.entry-sources button').trigger('click');
    expect(locateCitation).toHaveBeenCalledExactlyOnceWith(source);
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
