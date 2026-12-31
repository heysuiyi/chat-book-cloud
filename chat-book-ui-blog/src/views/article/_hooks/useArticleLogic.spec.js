// @vitest-environment jsdom
import { effectScope, ref } from 'vue';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { queryArticle } from '@/views/article/_domain/article.js';
import { checkLogin } from '@/utils/http.js';
import { notify } from '@/utils/feedback.js';
import { followUser } from '@/views/user/_domain/user.js';
import { recordArticleBrowse, updateCollection, updatePraise } from '@/views/article/_domain/interaction.js';
import { useArticleLogic } from './useArticleLogic.js';

vi.mock('@/utils/feedback.js', () => ({ notify: { success: vi.fn(), warning: vi.fn() } }));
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
    checkLogin.mockReturnValue(true);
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

it('isolates pending likes, favorites and follows by article and suppresses duplicate clicks', async () => {
    const id = ref('42');
    const logic = scope.run(() => useArticleLogic(id));
    queryArticle.mockResolvedValueOnce({ id: 42, userId: 7 })
        .mockResolvedValueOnce({ id: 84, userId: 8, praiseStat: 0, collectStat: 0 });
    let finish, finishFollow;
    const slow = new Promise(resolve => { finish = resolve; });
    updatePraise.mockReturnValueOnce(slow).mockResolvedValueOnce(1);
    updateCollection.mockReturnValueOnce(slow);
    followUser.mockReturnValueOnce(slow).mockReturnValueOnce(new Promise(resolve => { finishFollow = resolve; }));

    await logic.queryArticleRequest();
    const previous = [logic.handleLike(), logic.handleFavorite(), logic.handleFollow()];
    await Promise.all([logic.handleLike(), logic.handleFavorite()]);
    expect(updatePraise).toHaveBeenCalledTimes(1);
    expect(updateCollection).toHaveBeenCalledTimes(1);
    id.value = '84';
    await logic.queryArticleRequest();
    const following = logic.handleFollow();
    finish(1);
    await Promise.all(previous);
    expect(logic.praiseStat.value).toBe(0);
    expect(logic.collectStat.value).toBe(0);
    expect(notify.success).not.toHaveBeenCalled();
    expect(logic.authorActionLoading.value).toBe(true);
    await logic.handleLike();
    expect(logic.praiseStat.value).toBe(1);
    finishFollow();
    await following;
    expect(logic.authorActionLoading.value).toBe(false);
});

it('clears the previous article on navigation and allows retry after a failed request', async () => {
    const id = ref('42');
    const logic = scope.run(() => useArticleLogic(id));
    queryArticle.mockResolvedValueOnce({ id: 42, title: 'previous' })
        .mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({ id: 84 });
    await logic.queryArticleRequest();
    id.value = '84';
    await logic.queryArticleRequest();
    expect(logic.article.value.title).toBeUndefined();
    expect(logic.loadFailed.value).toBe(true);
    await logic.queryArticleRequest();
    expect(logic.loadFailed.value).toBe(false);
    expect(logic.article.value.id).toBe(84);
});
