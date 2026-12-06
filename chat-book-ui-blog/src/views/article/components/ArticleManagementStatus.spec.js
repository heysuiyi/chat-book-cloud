// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import ArticleManagementStatus from './ArticleManagementStatus.vue';
import { getModerationRevisionBase, requestArticleModerationReview, submitModerationRevision } from '../_domain/article.js';

vi.mock('../_domain/article.js', () => ({
    requestArticleModerationReview: vi.fn().mockResolvedValue(null),
    getModerationRevisionBase: vi.fn(),
    submitModerationRevision: vi.fn().mockResolvedValue(null)
}));

const article = {
    id: 10,
    status: 2,
    moderationId: 8,
    moderationReason: '需要核对出处',
    moderatedAt: '2026-12-06 15:38:56'
};

it('keeps the reason and time inside the expandable details and submits a review', async () => {
    const wrapper = mount(ArticleManagementStatus, { props: { article } });
    const details = wrapper.get('details');
    expect(details.element.open).toBe(false);
    expect(details.get('summary').text()).toBe('处置详情');
    expect(details.get('time').attributes('datetime')).toBe('2026-12-06T15:38:56');
    const appeal = wrapper.findAll('button').find(button => button.text() === '申诉原下架决定');
    expect(details.element.contains(appeal.element)).toBe(false);
    await appeal.trigger('click');
    expect(details.element.open).toBe(true);
    expect(details.text()).toContain('需要核对出处');
    await details.get('textarea').setValue('已提供原始出处');
    await details.get('form').trigger('submit');
    await flushPromises();
    expect(requestArticleModerationReview).toHaveBeenCalledWith(10, 8, '已提供原始出处');
    expect(wrapper.emitted('review-requested')).toHaveLength(1);
    expect(wrapper.get('[role="status"]').text()).toBe('申诉已提交');
});

it('shows the pending state for an already submitted request', () => {
    const wrapper = mount(ArticleManagementStatus, {
        props: { article: { ...article, moderationReview: { request: '核对出处', reviewedAt: null } } }
    });
    expect(wrapper.text()).toContain('等待管理员复审');
    expect(wrapper.get('[role="status"]').text()).toBe('申诉处理中');
    expect(wrapper.find('button').exists()).toBe(false);
});

it('loads, edits and sends a revision through its own submission path', async () => {
    getModerationRevisionBase.mockResolvedValue({ title: '旧标题', summary: '', content: '旧正文', contentFormat: 'MARKDOWN' });
    const wrapper = mount(ArticleManagementStatus, { props: { article } });
    await wrapper.findAll('button').find(button => button.text() === '修订后送审').trigger('click');
    expect(wrapper.get('details').element.open).toBe(true);
    await flushPromises();
    expect(getModerationRevisionBase).toHaveBeenCalledWith(10, 8);
    const form = wrapper.get('form');
    await form.findAll('textarea')[1].setValue('修改后的正文');
    await form.findAll('textarea')[2].setValue('补充出处');
    await form.trigger('submit');
    await flushPromises();
    expect(submitModerationRevision).toHaveBeenCalledWith(10, 8, {
        title: '旧标题', summary: '', content: '修改后的正文', contentFormat: 'MARKDOWN', reason: '补充出处'
    });
    expect(wrapper.text()).toContain('修订稿已送审');
});
