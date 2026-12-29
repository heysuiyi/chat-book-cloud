import { beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import { createAgentHistory } from './agentHistory.js';

vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn() } }));

describe('workspace history', () => {
    beforeEach(() => vi.resetAllMocks());

    it('keeps folders separate across concurrent expansion, pagination and search', async () => {
        const { bindings } = createAgentHistory();
        const late = Promise.withResolvers();
        request.get.mockImplementation(async (url, { params }) => {
            if (url === '/agent/session/workspaces') return { list: [{ id: 42, title: '骑行' }], total: 1 };
            if (params.workspaceId === 42 && !params.keyword) return late.promise;
            if (params.workspaceId === 43 && !params.keyword) return {
                list: [{ workspaceId: 43, id: params.pageNo }], total: 2
            };
            return { list: params.workspaceId === 42 ? [{ workspaceId: 42, id: 20, title: '路线' }] : [], total: 1 };
        });
        const first = bindings.loadWorkspaceSessions(42);
        await bindings.loadWorkspaceSessions(43);
        expect(bindings.workspaceThreads[43].hasMore).toBe(true);
        await bindings.loadWorkspaceSessions(43, true);
        expect(bindings.workspaceThreads[43].list.map(t => t.id)).toEqual([1, 2]);
        expect(bindings.workspaceThreads[42].loading).toBe(true);
        await bindings.refreshSessionHistory(' 路线 ');
        late.resolve({ list: [{ workspaceId: 42, id: 21 }], total: 1 });
        await first;
        expect(bindings.workspaceThreads[42].list.map(t => t.id)).toEqual([20]);
        expect(bindings.workspaceThreads[43].list).toEqual([]);
        expect(bindings.sessionHistory.value).toEqual([]);
        expect(bindings.workspaces.value[0].id).toBe(42);
        expect(request.get).toHaveBeenCalledWith('/agent/session/page', { params: {
            pageNo: 1, pageSize: 12, keyword: '路线'
        } });
    });

    it('keeps both the new folder and the new title when a previous list request finishes late', async () => {
        const { bindings, loadWorkspaces, recordWorkspace } = createAgentHistory();
        const old = Promise.withResolvers();
        request.get.mockReturnValueOnce(old.promise);
        const loading = loadWorkspaces();
        recordWorkspace({ id: 42, title: '新标题' });
        recordWorkspace({ id: 43, title: '新文章' });
        old.resolve({ list: [{ id: 42, title: '旧标题' }], total: 1 });
        await loading;
        expect(bindings.workspaces.value.map(article => article.title)).toEqual(['新文章', '新标题']);
        expect(bindings.hasMoreWorkspaces.value).toBe(false);
    });

    it('groups by workspace only, including chats with an unavailable draft and several distinct manuscripts', () => {
        const { bindings, upsertSessionHistory } = createAgentHistory();
        upsertSessionHistory({ id: 1, articleId: 42 });
        upsertSessionHistory({ id: 2, workspaceId: 8, articleId: 42 });
        upsertSessionHistory({ id: 3, workspaceId: 8, articleId: 55 });
        upsertSessionHistory({ id: 4, workspaceId: 8 });
        expect(bindings.sessionHistory.value.map(row => row.id)).toEqual([1]);
        expect(bindings.workspaceThreads[8].list.map(row => row.id)).toEqual([4, 3, 2]);
        expect(bindings.workspaceThreads[42]).toBeUndefined();
        expect(bindings.articleOfSession(1)).toBe(42);
        expect(bindings.articleOfSession(3)).toBe(55);
        expect(bindings.articleOfSession(4)).toBeNull();
    });

    it('discards cached threads and outstanding list requests on disconnect', async () => {
        const { bindings, clearHistory, upsertSessionHistory } = createAgentHistory();
        const old = Promise.withResolvers();
        request.get.mockReturnValue(old.promise);
        upsertSessionHistory({ id: 11, workspaceId: 42, title: '原账号的稿件' });
        const loading = bindings.refreshSessionHistory('原账号');
        clearHistory();
        old.resolve({ list: [{ id: 11, workspaceId: 42 }], total: 1 });
        await loading;
        expect(bindings.workspaceThreads).toEqual({});
        expect(bindings.workspaces.value).toEqual([]);
        expect(bindings.sessionHistory.value).toEqual([]);
        expect(bindings.sessionHistoryKeyword.value).toBe('');
    });

    it('never resurrects a moved or deleted chat when an older page arrives', async () => {
        const { bindings, upsertSessionHistory, forgetSession } = createAgentHistory();
        const old = Promise.withResolvers();
        request.get.mockReturnValueOnce(old.promise);
        const loading = bindings.fetchSessionHistory({ reset: true });
        upsertSessionHistory({ id: 11, workspaceId: 42, title: '已归入工作区' });
        forgetSession(12);
        old.resolve({ list: [{ id: 11 }, { id: 12 }, { id: 13 }], total: 3 });
        await loading;
        expect(bindings.sessionHistory.value.map(t => t.id)).toEqual([13]);
        expect(bindings.workspaceThreads[42].list.map(t => t.id)).toEqual([11]);
        expect(bindings.sessionHistoryTotal.value).toBe(1);
    });
});
