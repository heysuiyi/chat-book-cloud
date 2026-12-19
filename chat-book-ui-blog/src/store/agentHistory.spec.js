import { beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import { createAgentHistory } from './agentHistory.js';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn() } }));

describe('article workspace history', () => {
    beforeEach(() => vi.resetAllMocks());

    it('keeps folders separate across concurrent expansion, pagination and search', async () => {
        const { bindings } = createAgentHistory();
        const late = Promise.withResolvers();
        request.get.mockImplementation(async (url, { params }) => {
            if (url === '/agent/session/workspaces') return { list: [{ articleId: 42, title: '骑行' }], total: 1 };
            if (params.articleId === 42 && !params.keyword) return late.promise;
            if (params.articleId === 43 && !params.keyword) return {
                list: [{ articleId: 43, id: params.pageNo }], total: 2
            };
            return { list: params.articleId === 42 ? [{ articleId: 42, id: 20, title: '路线' }] : [], total: 1 };
        });
        const first = bindings.loadWorkspaceSessions(42);
        await bindings.loadWorkspaceSessions(43);
        expect(bindings.workspaceThreads[43].hasMore).toBe(true);
        await bindings.loadWorkspaceSessions(43, true);
        expect(bindings.workspaceThreads[43].list.map(t => t.id)).toEqual([1, 2]);
        expect(bindings.workspaceThreads[42].loading).toBe(true);
        await bindings.refreshSessionHistory(' 路线 ');
        late.resolve({ list: [{ articleId: 42, id: 21 }], total: 1 });
        await first;
        expect(bindings.workspaceThreads[42].list.map(t => t.id)).toEqual([20]);
        expect(bindings.workspaceThreads[43].list).toEqual([]);
        expect(bindings.sessionHistory.value).toEqual([]);
        expect(bindings.workspaceArticles.value[0].articleId).toBe(42);
        expect(request.get).toHaveBeenCalledWith('/agent/session/page', { params: {
            pageNo: 1, pageSize: 12, keyword: '路线'
        } });
    });

    it('keeps both the new folder and the new title when a previous list request finishes late', async () => {
        const { bindings, loadWorkspaces, recordWorkspaceArticle } = createAgentHistory();
        const old = Promise.withResolvers();
        request.get.mockReturnValueOnce(old.promise);
        const loading = loadWorkspaces();
        recordWorkspaceArticle({ articleId: 42, title: '新标题' });
        recordWorkspaceArticle({ articleId: 43, title: '新文章' });
        old.resolve({ list: [{ articleId: 42, title: '旧标题' }], total: 1 });
        await loading;
        expect(bindings.workspaceArticles.value.map(article => article.title)).toEqual(['新文章', '新标题']);
        expect(bindings.hasMoreWorkspaces.value).toBe(false);
    });

    it('discards cached threads and outstanding list requests on disconnect', async () => {
        const { bindings, clearHistory, upsertSessionHistory } = createAgentHistory();
        const old = Promise.withResolvers();
        request.get.mockReturnValue(old.promise);
        upsertSessionHistory({ id: 11, articleId: 42, title: '原账号的稿件' });
        const loading = bindings.refreshSessionHistory('原账号');
        clearHistory();
        old.resolve({ list: [{ id: 11, articleId: 42 }], total: 1 });
        await loading;
        expect(bindings.workspaceThreads).toEqual({});
        expect(bindings.workspaceArticles.value).toEqual([]);
        expect(bindings.sessionHistory.value).toEqual([]);
        expect(bindings.sessionHistoryKeyword.value).toBe('');
    });

    it('never resurrects a moved or deleted chat when an older page arrives', async () => {
        const { bindings, upsertSessionHistory, forgetSession } = createAgentHistory();
        const old = Promise.withResolvers();
        request.get.mockReturnValueOnce(old.promise);
        const loading = bindings.fetchSessionHistory({ reset: true });
        upsertSessionHistory({ id: 11, articleId: 42, title: '已归入工作区' });
        forgetSession(12);
        old.resolve({ list: [{ id: 11 }, { id: 12 }, { id: 13 }], total: 3 });
        await loading;
        expect(bindings.sessionHistory.value.map(t => t.id)).toEqual([13]);
        expect(bindings.workspaceThreads[42].list.map(t => t.id)).toEqual([11]);
        expect(bindings.sessionHistoryTotal.value).toBe(1);
    });
});
