// @vitest-environment jsdom
import { effectScope, ref } from 'vue';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { queryArticle } from '@/views/article/_domain/article.js';
import { recordArticleBrowse } from '@/views/article/_domain/interaction.js';
import { useArticleLogic } from './useArticleLogic.js';

vi.mock('@/utils/feedback.js', () => ({ notify: {} }));
vi.mock('@/utils/http.js', () => ({ checkLogin: vi.fn() }));
vi.mock('@/views/article/_domain/article.js', () => ({ queryArticle: vi.fn() }));
vi.mock('@/views/article/_domain/interaction.js', () => ({
    recordArticleBrowse: vi.fn(), updateCollection: vi.fn(), updatePraise: vi.fn()
}));
vi.mock('@/views/user/_domain/user.js', () => ({
    getUserBySelf: vi.fn(), getFriendRelation: vi.fn(), followUser: vi.fn(), unfollowUser: vi.fn()
}));

let scope;
beforeEach(() => {
    scope = effectScope();
    localStorage.clear();
    vi.resetAllMocks();
});
afterEach(() => scope.stop());

it.each([15, 16, 18, 0])('uses the returned reading count (%i) instead of assuming an increment', async count => {
    queryArticle.mockResolvedValueOnce({ id: 42, viewCount: 15 });
    recordArticleBrowse.mockResolvedValueOnce(count);
    const logic = scope.run(() => useArticleLogic(ref('42')));

    await logic.queryArticleRequest();

    expect(recordArticleBrowse).toHaveBeenCalledWith('42');
    expect(logic.article.value.viewCount).toBe(count);
});

it('keeps the detail count when browse recording fails', async () => {
    queryArticle.mockResolvedValueOnce({ id: 42, viewCount: 15 });
    recordArticleBrowse.mockRejectedValueOnce(new Error('offline'));
    const logic = scope.run(() => useArticleLogic(ref('42')));
    const errorLog = vi.spyOn(console, 'error').mockImplementation(() => {});
    try {
        await logic.queryArticleRequest();
        expect(logic.article.value.viewCount).toBe(15);
    } finally {
        errorLog.mockRestore();
    }
});

it('keeps the new article count when the previous browse response arrives late', async () => {
    let firstBrowse;
    queryArticle
        .mockResolvedValueOnce({ id: 42, viewCount: 15 })
        .mockResolvedValueOnce({ id: 84, viewCount: 80 });
    recordArticleBrowse
        .mockImplementationOnce(() => new Promise(resolve => { firstBrowse = resolve; }))
        .mockResolvedValueOnce(81);
    const articleId = ref('42');
    const logic = scope.run(() => useArticleLogic(articleId));

    const firstRequest = logic.queryArticleRequest();
    await vi.waitFor(() => expect(recordArticleBrowse).toHaveBeenCalledWith('42'));
    articleId.value = '84';
    await logic.queryArticleRequest();
    firstBrowse(16);
    await firstRequest;

    expect(logic.article.value).toMatchObject({ id: 84, viewCount: 81 });
});
