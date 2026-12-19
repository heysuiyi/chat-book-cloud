// @vitest-environment jsdom

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { nextTick, reactive } from 'vue';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { confirmAction } from '@/utils/feedback.js';
import SessionSidebar from './SessionSidebar.vue';

let store;
vi.mock('@/store/agentStudio.js', () => ({ useAgentStudioStore: () => store }));
vi.mock('@/utils/feedback.js', () => ({ confirmAction: vi.fn() }));

enableAutoUnmount(afterEach);

describe('SessionSidebar', () => {
    const close = vi.fn();
    const render = () => mount(SessionSidebar, { global: { provide: { workspaceMobilePanel: { close } } } });
    const button = (scope, title) => scope.findAll('button').find(item => item.text() === title);

    beforeEach(() => {
        vi.resetAllMocks();
        store = reactive({
            workspaceArticles: [{ articleId: 5, title: '写作方法', status: 'DRAFT' }, { articleId: 6, title: '春天', status: 'UNPUBLISHED' }],
            workspaceArticleId: 5,
            workspaceThreads: { 5: { list: [{ id: 51, title: '修改开头' }], hasMore: true } },
            sessionId: 51, sessionHistory: [{ id: 1, title: '日常聊天' }],
            hasMoreSessionHistory: true, hasMoreWorkspaces: true,
            openArticleWorkspace: vi.fn(), openSessionHistory: vi.fn(), openFreshSession: vi.fn(),
            loadMoreWorkspaces: vi.fn(), loadWorkspaceSessions: vi.fn(), loadMoreSessionHistory: vi.fn(),
            refreshSessionHistory: vi.fn(), isSessionRunning: vi.fn(), removeSession: vi.fn()
        });
    });

    afterEach(() => vi.useRealTimers());

    it('keeps new chat, new article and article conversations separate and closes the mobile panel on navigation', async () => {
        const sidebar = render();
        const workspaces = sidebar.get('[aria-label="文章工作区"]');
        const chats = sidebar.get('[aria-label="聊天"]');
        expect(workspaces.get('[aria-current="location"]').text()).toBe('写作方法');
        expect(workspaces.get('[aria-current="page"]').text()).toBe('修改开头');
        expect(chats.text()).not.toContain('修改开头');
        expect(workspaces.text()).not.toContain('日常聊天');

        await button(sidebar, '新聊天').trigger('click');
        expect(sidebar.find('.sidebar-actions [aria-label="新建文章"]').exists()).toBe(false);
        await workspaces.get('.group-header [aria-label="新建文章"]').trigger('click');
        expect(sidebar.emitted('create-article')).toHaveLength(1);
        await button(workspaces, '新对话').trigger('click');
        await button(workspaces, '春天').trigger('click');
        await button(chats, '日常聊天').trigger('click');
        expect(store.openFreshSession).toHaveBeenCalledOnce();
        expect(store.openArticleWorkspace.mock.calls).toEqual([[5], [6]]);
        expect(store.openSessionHistory).toHaveBeenCalledWith({ id: 1, title: '日常聊天' });
        expect(close).toHaveBeenCalledTimes(4);
    });

    it('keeps naming actions separate from navigation and limits renaming to editable articles', async () => {
        store.workspaceArticles.push({ articleId: 7, title: '已发布', status: 'PUBLISHED' },
            { articleId: 8, title: '待审核', status: 'PENDING_REVIEW' });
        const sidebar = render();
        expect(sidebar.findAll('.rename-action')).toHaveLength(2);
        await sidebar.get('[aria-label="重命名文章 春天"]').trigger('click');
        expect(sidebar.emitted('rename-article')[0][0]).toMatchObject({ articleId: 6, title: '春天' });
        expect(store.openArticleWorkspace).not.toHaveBeenCalled();
        expect(store.loadWorkspaceSessions).not.toHaveBeenCalled();
        await button(sidebar, '文章工作区').trigger('click');
        await sidebar.get('[aria-label="新建文章"]').trigger('click');
        expect(button(sidebar, '文章工作区').attributes('aria-expanded')).toBe('false');
        expect(close).not.toHaveBeenCalled();
    });

    it('independently expands and collapses folders and opens a conversation under its own article', async () => {
        const sidebar = render();
        await sidebar.get('[aria-label="展开工作区 春天"]').trigger('click');
        expect(store.loadWorkspaceSessions).toHaveBeenCalledWith(6);
        expect(store.openArticleWorkspace).not.toHaveBeenCalled();
        expect(close).not.toHaveBeenCalled();

        store.workspaceThreads[6] = { list: [{ id: 61, title: '花期' }] };
        await nextTick();
        expect(sidebar.findAll('.workspace-threads')).toHaveLength(2);
        await sidebar.get('[aria-label="收起工作区 春天"]').trigger('click');
        expect(sidebar.text()).not.toContain('花期');
        expect(sidebar.text()).toContain('修改开头');
        await sidebar.get('[aria-label="展开工作区 春天"]').trigger('click');
        expect(store.loadWorkspaceSessions).toHaveBeenCalledOnce();
        await button(sidebar, '花期').trigger('click');
        expect(store.openSessionHistory).toHaveBeenCalledWith({ id: 61, title: '花期', articleId: 6 });
    });

    it('pins a selected article outside the loaded page without duplicating it when the page arrives', async () => {
        store.workspaceArticleId = 8;
        store.workspaceArticleTitle = '外部打开的文章';
        const sidebar = render();
        expect(sidebar.get('.workspace-link').text()).toBe('外部打开的文章');
        store.workspaceArticles.push({ articleId: 8, title: '外部打开的文章' });
        await nextTick();
        expect(sidebar.findAll('.workspace-link')).toHaveLength(3);
        expect(sidebar.get('[aria-label="收起工作区 外部打开的文章"]').attributes('aria-expanded')).toBe('true');
    });

    it('paginates articles, threads and standalone chats separately and debounces one shared search', async () => {
        vi.useFakeTimers();
        const sidebar = render();
        await button(sidebar, '更多文章').trigger('click');
        await button(sidebar, '更多对话').trigger('click');
        await button(sidebar, '更多聊天').trigger('click');
        expect(store.loadMoreWorkspaces).toHaveBeenCalledOnce();
        expect(store.loadWorkspaceSessions).toHaveBeenCalledWith(5, true);
        expect(store.loadMoreSessionHistory).toHaveBeenCalledOnce();

        const input = sidebar.get('[aria-label="搜索文章和对话"]');
        await input.setValue('春');
        await input.setValue('春天');
        expect(store.refreshSessionHistory).not.toHaveBeenCalled();
        await vi.advanceTimersByTimeAsync(300);
        expect(store.refreshSessionHistory).toHaveBeenCalledExactlyOnceWith('春天');
        await sidebar.get('[aria-label="清空"]').trigger('click');
        await vi.advanceTimersByTimeAsync(300);
        expect(store.refreshSessionHistory.mock.calls).toEqual([['春天'], ['']]);
    });

    it('prevents deletion while a session runs and deletes only the confirmed conversation', async () => {
        store.isSessionRunning.mockImplementation(id => id === 1);
        const sidebar = render();
        expect(sidebar.get('[aria-label="删除会话 日常聊天"]').element.disabled).toBe(true);
        expect(sidebar.get('[aria-label="聊天"] [aria-label="任务进行中"]').exists()).toBe(true);
        const remove = sidebar.get('[aria-label="删除会话 修改开头"]');
        confirmAction.mockRejectedValueOnce('cancel').mockResolvedValueOnce('confirm');
        await remove.trigger('click');
        await flushPromises();
        expect(store.removeSession).not.toHaveBeenCalled();
        await remove.trigger('click');
        await flushPromises();
        expect(store.removeSession).toHaveBeenCalledExactlyOnceWith(51);
    });
});
