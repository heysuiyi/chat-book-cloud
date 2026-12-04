// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { createMemoryHistory, createRouter } from 'vue-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import BookEdition from './BookEdition.vue';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn() } }));

const firstId = 'cc6ea636-a615-4e57-831d-3419a042fa6b';
const nextId = '3bc3ed4d-0737-4aed-a535-57ec83360341';
const first = {
    editionId: firstId, sha256: 'a'.repeat(64),
    manuscript: { title: '第一次冻结', chapters: [{
        chapterId: 'experiment', title: '实验章', draftId: 24, versionNo: 3,
        facts: [{ factId: 'p95', scope: '固定负载', value: '40', unit: 'ms',
            quote: '固定负载下为 40 ms。', startOffset: 2, endOffset: 16 }]
    }] },
    chapterEvidence: [{ chapterId: 'experiment', reviewedVersionNo: 2,
        claims: [{ claim: '固定负载延迟降低。', evidence: [{ sourceId: 'benchmark', version: 'v1', quote: '原始试验录。' }] }]
    }]
};
const next = { ...first, editionId: nextId, manuscript: { ...first.manuscript, title: '新版冻结' } };

describe('BookEdition', () => {
    let page;
    let router;

    beforeEach(() => {
        vi.resetAllMocks();
        router = createRouter({
            history: createMemoryHistory(),
            routes: [
                { name: 'BookEdition', path: '/creative/books/editions/:editionId?', component: BookEdition },
                { name: 'BookCheck', path: '/creative/books/check', component: { template: '<div/>' } }
            ]
        });
    });

    afterEach(() => page?.unmount());

    async function openEdition(editionId) {
        await router.push({ name: 'BookEdition', params: editionId ? { editionId } : {} });
        page = mount(BookEdition, { global: { plugins: [router] } });
        await flushPromises();
    }

    it('opens a stored edition by ID and shows the saved chapter and evidence versions', async () => {
        request.get.mockResolvedValueOnce(first);
        await openEdition(firstId);

        expect(request.get).toHaveBeenCalledExactlyOnceWith(`/article/book/editions/${firstId}`);
        expect(page.get('#frozen-manuscript').text()).toBe(first.manuscript.title);
        expect(page.text()).toContain(first.sha256);
        expect(page.text()).toContain('实验章 · 草稿 24 · v3');
        expect(page.text()).toContain('固定负载下为 40 ms。');
        expect(page.text()).toContain('审稿依据 · v2');
        expect(page.text()).toContain('benchmark · v1');
        expect(page.text()).toContain('原始试验录。');
    });

    it('keeps the active receipt if an old route finishes after a newer lookup', async () => {
        let finish;
        request.get.mockReturnValueOnce(new Promise(resolve => { finish = resolve; })).mockResolvedValueOnce(next);
        await openEdition(firstId);
        await page.get('#book-edition-id').setValue(nextId);
        await router.push({ name: 'BookEdition', params: { editionId: nextId } });
        await flushPromises();
        finish(first);
        await flushPromises();
        expect(page.get('#frozen-manuscript').text()).toBe(next.manuscript.title);
    });

    it('checks the ID before navigating and uses the frozen resource for downloads', async () => {
        request.get.mockResolvedValueOnce(first).mockResolvedValueOnce(new Blob(['{"code":400}'], { type: 'application/json' }));
        await openEdition();
        await page.get('#book-edition-id').setValue('unknown');
        await page.get('form').trigger('submit');
        expect(page.get('#book-edition-id-error').text()).toContain('有效的书稿版本 ID');
        expect(request.get).not.toHaveBeenCalled();

        await page.get('#book-edition-id').setValue(firstId);
        await page.get('form').trigger('submit');
        await flushPromises();
        expect(router.currentRoute.value.params.editionId).toBe(firstId);
        await page.findAll('button').find(button => button.text() === '下载冻结的 Markdown').trigger('click');
        await flushPromises();
        expect(request.get).toHaveBeenLastCalledWith(`/article/book/editions/${firstId}/markdown`, { responseType: 'blob' });
        expect(page.get('[role="alert"]').text()).toBe('服务端未返回书稿 Markdown。');
    });
});
