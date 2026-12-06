// @vitest-environment jsdom

import { mount, RouterLinkStub } from '@vue/test-utils';
import { expect, it } from 'vitest';
import ArticleListCard from './ArticleListCard.vue';

it('distinguishes shared topics from shared reader tasks and hides unsupported explanations', async () => {
    const topic = { id: 2, code: 'TOPIC_REDIS', name: 'Redis' };
    const readerTasks = [
        { id: 3, code: 'READER_TASK_TROUBLESHOOT', name: '排查故障' },
        { id: 4, code: 'READER_TASK_DO', name: '完成操作' },
        { id: 5, code: 'READER_TASK_REFERENCE', name: '查阅参考' }
    ];
    const article = { id: 1, title: 'Redis 排查' };
    const wrapper = mount(ArticleListCard, {
        props: { post: { ...article, matchedTopics: [topic], matchedReaderTasks: readerTasks } },
        global: { stubs: { RouterLink: true } }
    });
    expect(wrapper.get('.row-topic').text()).toBe('共同主题 · Redis');
    expect(wrapper.get('.row-reader-task').text()).toBe('共同用途 · 排查故障、完成操作');

    await wrapper.setProps({ post: { ...article, matchedTopics: [topic], matchedReaderTasks: [] } });
    expect(wrapper.get('.row-topic').text()).toBe('共同主题 · Redis');
    expect(wrapper.find('.row-reader-task').exists()).toBe(false);

    await wrapper.setProps({ post: { ...article, systemTags: ['Redis'], matchedReaderTasks: readerTasks } });
    expect(wrapper.find('.row-topic').exists()).toBe(false);
    expect(wrapper.find('.row-reader-task').exists()).toBe(false);
    wrapper.unmount();
});

it('keeps the title link without the card-wide click target in article management', async () => {
    const wrapper = mount(ArticleListCard, {
        props: { post: { id: 1, title: '治理下架文章' } },
        global: { stubs: { RouterLink: RouterLinkStub } }
    });
    expect(wrapper.classes()).toContain('article-row--stretched-link');
    await wrapper.setProps({ titleLinkOnly: true });
    expect(wrapper.classes()).not.toContain('article-row--stretched-link');
    expect(wrapper.getComponent(RouterLinkStub).props('to')).toMatchObject({ name: 'Article', params: { id: 1 } });
});
