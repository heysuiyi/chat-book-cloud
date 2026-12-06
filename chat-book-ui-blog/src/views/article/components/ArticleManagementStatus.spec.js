// @vitest-environment jsdom

import { enableAutoUnmount, flushPromises, mount, RouterLinkStub } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import ArticleManagementStatus from './ArticleManagementStatus.vue';
import { requestArticleModerationReview } from '../_domain/article.js';

vi.mock('../_domain/article.js', () => ({
    requestArticleModerationReview: vi.fn().mockResolvedValue(null)
}));
enableAutoUnmount(afterEach);
const nativeShowModal = HTMLDialogElement.prototype.showModal;
const nativeClose = HTMLDialogElement.prototype.close;
beforeEach(() => {
    HTMLDialogElement.prototype.showModal = function () { this.open = true; };
    HTMLDialogElement.prototype.close = function () { this.open = false; };
});
afterEach(() => {
    HTMLDialogElement.prototype.showModal = nativeShowModal;
    HTMLDialogElement.prototype.close = nativeClose;
});

const article = {
    id: 10,
    status: 2,
    moderationId: 8,
    moderationReason: '需要核对出处',
    moderatedAt: '2026-12-06 15:38:56'
};

function mountStatus(current = article) {
    return mount(ArticleManagementStatus, {
        props: { article: current },
        global: { stubs: { RouterLink: RouterLinkStub, Teleport: true } },
        attachTo: document.body
    });
}

it('opens an appeal dialog while keeping the details collapsed', async () => {
    const wrapper = mountStatus();
    const details = wrapper.get('details');
    expect(details.element.open).toBe(false);
    expect(details.get('summary').text()).toBe('处置详情');
    expect(details.get('time').attributes('datetime')).toBe('2026-12-06T15:38:56');
    const appeal = wrapper.findAll('button').find(button => button.text() === '申诉原下架决定');
    expect(details.element.contains(appeal.element)).toBe(false);
    await appeal.trigger('click');
    expect(details.element.open).toBe(false);
    const dialog = wrapper.get('dialog[open]');
    expect(dialog.text()).toContain('需要核对出处');
    await dialog.get('textarea').setValue('已提供原始出处');
    await dialog.get('form').trigger('submit');
    await flushPromises();
    expect(requestArticleModerationReview).toHaveBeenCalledWith(10, 8, '已提供原始出处');
    expect(wrapper.emitted('review-requested')).toHaveLength(1);
    expect(wrapper.get('[role="status"]').text()).toBe('申诉已提交');
    expect(wrapper.find('dialog[open]').exists()).toBe(false);
});

it('shows the pending state for an already submitted request', () => {
    const wrapper = mountStatus({ ...article, moderationReview: { request: '核对出处', reviewedAt: null } });
    expect(wrapper.text()).toContain('等待管理员复审');
    expect(wrapper.get('[role="status"]').text()).toBe('申诉处理中');
    expect(wrapper.find('button').exists()).toBe(false);
});

it('links revision to the article editor with the article and moderation IDs', () => {
    const wrapper = mountStatus();
    const link = wrapper.getComponent(RouterLinkStub);
    expect(link.text()).toBe('修订后送审');
    expect(link.props('to')).toEqual({ name: 'EditModerationRevision', params: { id: 10, moderationId: 8 } });
});
