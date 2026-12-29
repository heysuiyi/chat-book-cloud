import { computed, reactive, ref, toRef } from 'vue';
import { getAgentSessionPage, getAgentWorkspaces } from '@/views/creator/_domain/agent.js';
import { notify } from '@/utils/feedback.js';

function page() {
    return reactive({ list: [], total: 0, number: 0, loading: false, loadingMore: false, hasMore: false, request: 0 });
}

// Each expanded folder paginates independently. A stale search can never replace a newer page.
export function createAgentHistory() {
    const chats = page();
    const workspaces = page();
    const workspaceThreads = reactive({});
    const keyword = ref('');
    const threadPage = id => workspaceThreads[id] ??= page();
    const changes = new WeakMap();

    function clearHistory() {
        keyword.value = '';
        for (const target of [chats, workspaces, ...Object.values(workspaceThreads)]) {
            changes.delete(target);
            Object.assign(target, page(), { request: target.request + 1 });
        }
        for (const id of Object.keys(workspaceThreads)) delete workspaceThreads[id];
    }

    async function load(target, fetch, append) {
        if (append && (target.loading || target.loadingMore || !target.hasMore)) return;
        const serial = ++target.request;
        // During an in-flight request a chat may move, be deleted, or receive a reply.
        // Replay those changes over the response so a slow page cannot put it back.
        const pending = new Map();
        changes.set(target, pending);
        const number = append ? target.number + 1 : 1;
        target.loading = !append;
        target.loadingMore = append;
        try {
            const response = await fetch(number, 12, keyword.value);
            if (serial !== target.request || !Array.isArray(response?.list)) return;
            const next = append ? [...target.list, ...response.list] : response.list;
            target.list = [...new Map(next.map(item => [item.id, item])).values()];
            target.number = number;
            target.total = Number(response.total ?? target.list.length);
            for (const [id, item] of pending) {
                if (target === workspaces) {
                    putWorkspace(item);
                    continue;
                }
                forget(target, id);
                if (item) prepend(target, item);
            }
            target.hasMore = response.list.length > 0 && target.list.length < target.total;
        } catch {
            if (serial === target.request) notify.error('加载列表失败，请重试');
        } finally {
            if (serial === target.request) {
                changes.delete(target);
                target.loading = target.loadingMore = false;
            }
        }
    }

    const loadWorkspaceSessions = (id, append = false) => load(threadPage(id),
        (n, size, query) => getAgentSessionPage(n, size, query, Number(id)), append);
    const loadWorkspaces = (append = false) => load(workspaces, getAgentWorkspaces, append);
    const fetchSessionHistory = ({ reset = false } = {}) => load(chats, getAgentSessionPage, !reset);

    function refreshSessionHistory(search = keyword.value) {
        keyword.value = search.trim();
        return Promise.all([fetchSessionHistory({ reset: true }), loadWorkspaces(),
            ...Object.keys(workspaceThreads).map(id => loadWorkspaceSessions(id))]);
    }

    function forget(target, id) {
        const index = target.list.findIndex(item => item.id === id);
        if (index < 0) return;
        target.list.splice(index, 1);
        target.total = Math.max(0, target.total - 1);
    }

    function forgetSession(id) {
        for (const target of [chats, ...Object.values(workspaceThreads)]) {
            changes.get(target)?.set(id, null);
            forget(target, id);
        }
    }

    function prepend(target, item) {
        target.list.unshift(item);
        target.total++;
    }

    function putWorkspace(item) {
        const index = workspaces.list.findIndex(row => row.id === item.id);
        if (index >= 0) workspaces.list.splice(index, 1);
        else workspaces.total++;
        workspaces.list.unshift(item);
    }

    function recordWorkspace(space) {
        if (keyword.value) return void refreshSessionHistory('');
        changes.get(workspaces)?.set(space.id, space);
        putWorkspace(space);
    }

    function forgetWorkspace(id) {
        const group = workspaceThreads[id];
        if (group) group.request++;
        delete workspaceThreads[id];
        workspaces.request++;
        forget(workspaces, id);
    }

    function upsertSessionHistory(item) {
        const target = item.workspaceId ? threadPage(item.workspaceId) : chats;
        forgetSession(item.id);
        if (keyword.value && !item.title.toLowerCase().includes(keyword.value.toLowerCase())) return;
        changes.get(target)?.set(item.id, item);
        prepend(target, item);
    }

    function articleOfSession(id) {
        for (const target of [chats, ...Object.values(workspaceThreads)]) {
            const item = target.list.find(row => row.id === id);
            if (item) return item.articleId ?? null;
        }
        return null;
    }

    return {
        upsertSessionHistory, forgetSession, loadWorkspaces, clearHistory, recordWorkspace, forgetWorkspace,
        bindings: {
            sessionHistory: toRef(chats, 'list'), sessionHistoryTotal: toRef(chats, 'total'),
            sessionHistoryLoading: toRef(chats, 'loading'), sessionHistoryLoadingMore: toRef(chats, 'loadingMore'),
            sessionHistoryKeyword: keyword, hasSessionHistory: computed(() => chats.list.length > 0),
            hasMoreSessionHistory: toRef(chats, 'hasMore'), loadMoreSessionHistory: () => fetchSessionHistory(),
            workspaceThreads, workspaces: toRef(workspaces, 'list'), workspacesLoading: toRef(workspaces, 'loading'),
            hasMoreWorkspaces: toRef(workspaces, 'hasMore'), loadMoreWorkspaces: () => loadWorkspaces(true),
            fetchSessionHistory, refreshSessionHistory, loadWorkspaceSessions, articleOfSession
        }
    };
}
