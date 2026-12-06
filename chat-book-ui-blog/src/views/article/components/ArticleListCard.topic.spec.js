// @vitest-environment jsdom

import { mount, RouterLinkStub } from '@vue/test-utils';
import { expect, it } from 'vitest';
import ArticleListCard from './ArticleListCard.vue';

it('renders shared catalog topic names only when the recommendation supplies evidence', async () => {
    const wrapper = mount(ArticleListCard, {
        props: { post: { id: 1, title: 'Redis 排查', matchedTopics: [{ id: 2, code: 'TOPIC_REDIS', name: 'Redis' }] } },
        global: { stubs: { RouterLink: true } }
    });
    expect(wrapper.get('.row-topic').text()).toBe('共同主题 · Redis');
    await wrapper.setProps({ post: { id: 1, title: 'Redis 排查', systemTags: ['Redis'] } });
    expect(wrapper.find('.row-topic').exists()).toBe(false);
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
