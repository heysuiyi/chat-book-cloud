// @vitest-environment jsdom

import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import { getRelatedPage } from '../_domain/article.js';
import RelatedCard from './RelatedCard.vue';

vi.mock('../_domain/article.js', () => ({ getRelatedPage: vi.fn() }));

let wrapper;
afterEach(() => {
    wrapper?.unmount();
    vi.resetAllMocks();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.useRealTimers();
});

it('only reports visible related cards and their clicks against the related batch', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    const send = vi.fn().mockResolvedValue({ ok: true });
    vi.stubGlobal('fetch', send);
    vi.spyOn(document, 'hidden', 'get').mockReturnValue(false);
    let notify;
    vi.stubGlobal('IntersectionObserver', class {
        constructor(callback) { notify = callback; }
        observe() {}
        unobserve() {}
        disconnect() {}
        takeRecords() { return []; }
    });
    getRelatedPage.mockResolvedValue({
        list: [{ id: 42, title: 'Related article' }],
        recommendationId: 'related-batch'
    });
    wrapper = mount(RelatedCard, {
        props: { articleId: 50 },
        global: { stubs: { RouterLink: RouterLinkStub } }
    });
    await flushPromises();
    expect(getRelatedPage).toHaveBeenCalledWith(50, 1, 10);
    expect(send).not.toHaveBeenCalled();

    const card = wrapper.get('[data-recommended-article-id="42"]');
    const title = card.getComponent(RouterLinkStub);
    expect(title.props('to')).toMatchObject({
        name: 'Article', params: { id: 42 },
        state: { articleRecommendation: { batchId: 'related-batch', articleId: '42', surface: 'related' } }
    });
    notify([{ target: card.element, isIntersecting: true, intersectionRatio: 0.5 }]);
    vi.advanceTimersByTime(999);
    expect(send).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1);
    await card.get('.row-title a').trigger('click');

    expect(send.mock.calls.map(([url, options]) => [url, Object.fromEntries(options.body)])).toEqual([
        [expect.stringMatching(/\/api\/article\/relatedRecommendationEvent$/),
            { recommendationId: 'related-batch', articleId: '42', event: 'IMPRESSION' }],
        [expect.stringMatching(/\/api\/article\/relatedRecommendationEvent$/),
            { recommendationId: 'related-batch', articleId: '42', event: 'CLICK' }]
    ]);
});

it('ignores an older source response and still renders lists without a tracking batch', async () => {
    const send = vi.fn().mockResolvedValue({ ok: true });
    vi.stubGlobal('fetch', send);
    let resolveOld;
    getRelatedPage.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve; }));
    getRelatedPage.mockResolvedValueOnce({ records: [{ id: 15, title: 'Current source article' }] });
    wrapper = mount(RelatedCard, {
        props: { articleId: 50 },
        global: { stubs: { RouterLink: RouterLinkStub } }
    });
    await wrapper.setProps({ articleId: 51 });
    await flushPromises();
    resolveOld({ list: [{ id: 16, title: 'Stale source article' }], recommendationId: 'old-batch' });
    await flushPromises();
    expect(wrapper.text()).toContain('Current source article');
    expect(wrapper.text()).not.toContain('Stale source article');
    expect(wrapper.getComponent(RouterLinkStub).props('to').state).toBeUndefined();
    await wrapper.get('.row-title a').trigger('click');
    expect(send).not.toHaveBeenCalled();
});
