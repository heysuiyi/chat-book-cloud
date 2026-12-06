import { afterEach, expect, it, vi } from 'vitest';
import { getFollowCounts, getUserBySelf } from '@/views/user/_domain/user.js';
import { getCreatorDashboard, getUserArticlePage } from '@/views/article/_domain/article.js';
import { useProfileLogic } from './useProfileLogic.js';

vi.mock('@/views/user/_domain/user.js', () => ({ getFollowCounts: vi.fn(), getUserBySelf: vi.fn() }));
vi.mock('@/views/article/_domain/article.js', () => ({ getCreatorDashboard: vi.fn(), getUserArticlePage: vi.fn() }));

afterEach(() => vi.restoreAllMocks());

it('uses published totals and social counts even when the account response only contains profile fields', async () => {
    getUserBySelf.mockResolvedValue({ username: '作者' });
    getUserArticlePage.mockResolvedValue({ list: [{ id: 1, viewCount: 3 }], total: 24 });
    getCreatorDashboard.mockResolvedValue({ totals: { articleCount: 24, viewCount: 120, praiseCount: 6 } });
    getFollowCounts.mockResolvedValue({ fansCount: 4, followCount: 0 });
    const { loadProfile, statistics } = useProfileLogic();

    await loadProfile();

    expect(statistics.value).toEqual({ articleCount: 24, viewCount: 120, praiseCount: 6, fansCount: 4, followCount: 0 });
});

it('keeps a real zero and leaves unavailable totals unset when the interaction request fails', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    getUserBySelf.mockResolvedValue({ username: '作者' });
    getUserArticlePage.mockResolvedValue({ list: [], total: 0 });
    getCreatorDashboard.mockRejectedValue(new Error('统计暂不可用'));
    getFollowCounts.mockResolvedValue({ fansCount: 0, followCount: 2 });
    const { loadProfile, statistics } = useProfileLogic();

    await loadProfile();

    expect(statistics.value).toEqual({ articleCount: 0, viewCount: undefined, praiseCount: undefined, fansCount: 0, followCount: 2 });
});
