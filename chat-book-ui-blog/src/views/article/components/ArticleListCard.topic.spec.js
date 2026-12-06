// @vitest-environment jsdom

import { mount } from '@vue/test-utils';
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
