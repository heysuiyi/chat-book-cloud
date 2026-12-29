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
            workspaces: [{ id: 5, title: '写作方法' }, { id: 6, title: '春天' }],
            activeWorkspaceId: 5,
            workspaceThreads: { 5: { list: [{ id: 51, title: '修改开头' }], hasMore: true } },
            sessionId: 51, sessionHistory: [{ id: 1, title: '日常聊天' }],
            hasMoreSessionHistory: true, hasMoreWorkspaces: true,
            openSessionHistory: vi.fn(), openFreshSession: vi.fn(),
            loadMoreWorkspaces: vi.fn(), loadWorkspaceSessions: vi.fn(), loadMoreSessionHistory: vi.fn(),
            refreshSessionHistory: vi.fn(), isSessionRunning: vi.fn(), removeSession: vi.fn()
        });
    });

    afterEach(() => vi.useRealTimers());

    it('keeps new chat, new workspace and workspace conversations separate and closes the mobile panel on navigation', async () => {
        const sidebar = render();
        const workspaces = sidebar.get('[aria-label="工作区"]');
        const chats = sidebar.get('[aria-label="最近对话"]');
        expect(workspaces.get('[aria-current="location"]').text()).toBe('写作方法');
        expect(workspaces.get('[aria-current="page"]').text()).toBe('修改开头');
        expect(chats.text()).not.toContain('修改开头');
        expect(workspaces.text()).not.toContain('日常聊天');

        await button(sidebar, '新聊天').trigger('click');
        expect(sidebar.find('.sidebar-actions [aria-label="新建工作区"]').exists()).toBe(false);
        await workspaces.get('.group-header [aria-label="新建工作区"]').trigger('click');
        expect(sidebar.emitted('create-space')).toHaveLength(1);
        expect(workspaces.find('.workspace-threads .new-thread').exists()).toBe(false);
        await workspaces.get('.workspace-row [aria-label="新对话 写作方法"]').trigger('click');
        expect(sidebar.emitted('new-thread')).toEqual([[5]]);
        await button(workspaces, '春天').trigger('click');
        await button(chats, '日常聊天').trigger('click');
        expect(store.openFreshSession).toHaveBeenCalledOnce();
        expect(sidebar.emitted('new-thread')).toEqual([[5], [6]]);
        expect(store.openSessionHistory).toHaveBeenCalledWith({ id: 1, title: '日常聊天' });
        expect(close).toHaveBeenCalledTimes(4);
    });

    it('starts a thread in an empty workspace even when no article exists', async () => {
        store.workspaces.push({ id: 7, title: '新选题' });
        const sidebar = render();
        const action = sidebar.get('[aria-label="新对话 新选题"]');
        expect(action.attributes('title')).toBe('新对话');
        expect(sidebar.find('[aria-label="重命名文章 新选题"]').exists()).toBe(false);
        await action.trigger('click');
        expect(sidebar.emitted('new-thread')).toEqual([[7]]);
        expect(sidebar.get('[aria-label="收起工作区 新选题"]').attributes('aria-expanded')).toBe('true');
        expect(close).toHaveBeenCalledOnce();
        expect(store.openFreshSession).not.toHaveBeenCalled();
    });

    it('keeps workspace naming independent from articles and navigation', async () => {
        const sidebar = render();
        expect(sidebar.findAll('.rename-action')).toHaveLength(2);
        await sidebar.get('[aria-label="重命名工作区 春天"]').trigger('click');
        expect(sidebar.emitted('rename-space')[0][0]).toMatchObject({ id: 6, title: '春天' });
        expect(sidebar.emitted('new-thread')).toBeUndefined();
        expect(store.loadWorkspaceSessions).not.toHaveBeenCalled();
        await button(sidebar, '工作区').trigger('click');
        await sidebar.get('[aria-label="新建工作区"]').trigger('click');
        expect(button(sidebar, '工作区').attributes('aria-expanded')).toBe('false');
        expect(close).not.toHaveBeenCalled();
    });

    it('independently expands and collapses folders and opens a conversation under its own workspace', async () => {
        const sidebar = render();
        await sidebar.get('[aria-label="展开工作区 春天"]').trigger('click');
        expect(store.loadWorkspaceSessions).toHaveBeenCalledWith(6);
        expect(sidebar.emitted('new-thread')).toBeUndefined();
        expect(close).not.toHaveBeenCalled();

        store.workspaceThreads[6] = { list: [{ id: 61, title: '花期', workspaceId: 6, articleId: 36 }] };
        await nextTick();
        expect(sidebar.findAll('.workspace-threads')).toHaveLength(2);
        await sidebar.get('[aria-label="收起工作区 春天"]').trigger('click');
        expect(sidebar.text()).not.toContain('花期');
        expect(sidebar.text()).toContain('修改开头');
        await sidebar.get('[aria-label="展开工作区 春天"]').trigger('click');
        expect(store.loadWorkspaceSessions).toHaveBeenCalledOnce();
        await button(sidebar, '花期').trigger('click');
        expect(store.openSessionHistory).toHaveBeenCalledWith({ id: 61, title: '花期', workspaceId: 6, articleId: 36 });
    });

    it('pins a selected workspace outside the loaded page without duplicating it when the page arrives', async () => {
        store.activeWorkspaceId = 8;
        store.activeWorkspace = { id: 8, title: '外部打开的工作区' };
        const sidebar = render();
        expect(sidebar.get('.workspace-link').text()).toBe('外部打开的工作区');
        store.workspaces.push({ id: 8, title: '外部打开的工作区' });
        await nextTick();
        expect(sidebar.findAll('.workspace-link')).toHaveLength(3);
        expect(sidebar.get('[aria-label="收起工作区 外部打开的工作区"]').attributes('aria-expanded')).toBe('true');
    });

    it('paginates workspaces, threads and standalone chats separately and debounces one shared search', async () => {
        vi.useFakeTimers();
        const sidebar = render();
        await button(sidebar, '更多工作区').trigger('click');
        await button(sidebar, '更多对话').trigger('click');
        await button(sidebar, '更多最近对话').trigger('click');
        expect(store.loadMoreWorkspaces).toHaveBeenCalledOnce();
        expect(store.loadWorkspaceSessions).toHaveBeenCalledWith(5, true);
        expect(store.loadMoreSessionHistory).toHaveBeenCalledOnce();

        const input = sidebar.get('[aria-label="搜索工作区和对话"]');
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
        expect(sidebar.get('[aria-label="最近对话"] [aria-label="任务进行中"]').exists()).toBe(true);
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
