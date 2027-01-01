// @vitest-environment jsdom

import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { RouterView } from 'vue-router';
import router from '@/router/index.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import request from '@/utils/http.js';
import * as feedback from '@/utils/feedback.js';
import RichTextEditor from '@/components/common/rich-text/RichTextEditor.vue';

const { events, send } = vi.hoisted(() => ({ events: new Map(), send: vi.fn() }));
vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn(), delete: vi.fn() } }));
vi.mock('@/utils/websocket.js', () => ({
    formatWsUrl: () => 'ws://localhost',
    default: class {
        on(event, handler) { events.set(event, handler); }
        onOpen() {}
        onClose() {}
        onError() {}
        connect() {}
        close() {}
        isConnected() { return true; }
        send(...args) { return send(...args); }
    }
}));

enableAutoUnmount(afterEach);
const nativeShowModal = HTMLDialogElement.prototype.showModal;
const nativeClose = HTMLDialogElement.prototype.close;

describe('Agent Studio writing workspace', () => {
    let page;
    let store;
    const byLabel = label => page.get(`[aria-label="${label}"]`);
    const titleDialog = () => new DOMWrapper(document.querySelector('.workspace-title-dialog[open]'));
    const waitForEditor = () => vi.waitFor(() => page.get('.ProseMirror'), { timeout: 4000 });
    const tab = key => page.get('#canvas-tab-' + key);
    async function openBlankArticle() {
        await byLabel('展开写作画布').trigger('click');
        await byLabel('打开文章').trigger('click');
    }

    async function openModelSettings() {
        expect(page.find('.section-heading [aria-label="模型设置"]').exists()).toBe(false);
        await byLabel('账户菜单').trigger('click');
        await new DOMWrapper(document.querySelector('[aria-label="模型设置"]')).trigger('click');
    }

    async function openStudio(path) {
        const pinia = createPinia();
        await router.push(path);
        page = mount(RouterView, { attachTo: document.body, global: { plugins: [pinia, router] } });
        store = useAgentStudioStore(pinia);
        await flushPromises();
    }

    function completeReply(content) {
        const { sessionId, requestId } = send.mock.lastCall[1];
        events.get('message.completed')({ sessionId, requestId, finalMessage: { id: 12, role: 'ASSISTANT', content } });
        return flushPromises();
    }

    const localModel = { id: 'minicpm5-15b-a2.5b', label: '小砚（本地）', efforts: ['none', 'low', 'high'] };
    function restoreModel(modelId, catalog) {
        localStorage.setItem('chat-book.agent-models.v1', JSON.stringify({
            selection: { providerId: 'openai', modelId }, effort: 'high', miniCpmEffort: 'low'
        }));
        const get = request.get.getMockImplementation();
        request.get.mockImplementation(async (url, options) => {
            if (url === '/agent/models/providers') return {
                managed: true, defaultProviderId: 'openai',
                providers: [{ id: 'openai', label: 'OpenAI', configured: true, defaultModel: null }]
            };
            if (url === '/agent/models' && options.params.providerId === 'openai') return catalog;
            return get(url, options);
        });
    }

    beforeEach(() => {
        HTMLDialogElement.prototype.showModal = function () { this.open = true; };
        HTMLDialogElement.prototype.close = function () { this.open = false; };
        vi.resetAllMocks();
        events.clear();
        send.mockReturnValue(true);
        vi.stubGlobal('scrollTo', vi.fn());
        vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener() {}, removeEventListener() {} }));
        localStorage.setItem('token', 'test');
        request.get.mockImplementation(async (url, { params } = {}) => {
            if (url === '/user/bySelf') return { id: 7, userId: 7 };
            if (url === '/agent/session/detail') {
                const articleId = [41, 43].includes(params.sessionId) ? 42 : null;
                return { session: { id: params.sessionId, title: '测试会话', articleId },
                    workspace: { articleId, title: articleId ? '已有文章' : null, versionNo: articleId ? 3 : null, tools: [] } };
            }
            if (url === '/agent/session/page' && !params.workspaceId) return {
                list: [41, 43].map(id => ({ id, title: '对话 ' + id, articleId: 42 })), total: 2
            };
            if (url === '/agent/session/page') return { list: [], total: 0 };
            if (url === '/agent/session/workspaces') return { list: [{ id: 8, title: '日报' }], total: 1 };
            if (url === '/agent/session/workspace') return { id: params.workspaceId, title: '日报' };
            if (url === '/agent/session/context') return {
                articleId: params.articleId ?? null, title: params.articleId ? '已有文章' : null, tools: []
            };
            if (url === '/agent/models/providers') return { providers: [] };
            if (url === '/agent/writing-permissions') return { approvalMode: 'manual' };
            if (url === '/article/query') return {
                id: params.id, status: 0, title: '已有文章', contentFormat: 'MARKDOWN', content: '## 第一节\n\n正文内容', currentVersionNo: 3
            };
            return [];
        });
    });

    afterEach(() => {
        HTMLDialogElement.prototype.showModal = nativeShowModal;
        HTMLDialogElement.prototype.close = nativeClose;
        vi.restoreAllMocks();
        vi.unstubAllGlobals();
        localStorage.clear();
    });

    it('keeps ordinary chat independent of the editor and article APIs', async () => {
        await openStudio('/creative/agent');
        expect(page.get('.welcome-title').text()).toBe('今天想写点什么？');
        expect(page.find('.chat-welcome p').exists()).toBe(true);
        expect(byLabel('写作画布').isVisible()).toBe(false);
        request.post.mockResolvedValueOnce({ sessionId: 11 });
        const input = page.get('.message-composer textarea');
        await input.setValue('你好');
        await input.trigger('keydown', { key: 'Enter' });
        await flushPromises();

        expect(router.currentRoute.value.path).toBe('/creative/agent/11');
        expect(send).toHaveBeenCalledWith('message.create', expect.objectContaining({ content: '你好' }));
        await completeReply('你好！');
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(page.findComponent(RichTextEditor).exists()).toBe(false);
        expect([...request.get.mock.calls, ...request.post.mock.calls].some(([url]) => url.startsWith('/article/'))).toBe(false);
    });

    it('waits for the published catalog before sending with a deleted browser preference', async () => {
        const { promise, resolve } = Promise.withResolvers();
        restoreModel('minicpm5-2b', promise);
        await openStudio('/creative/agent/11');
        const sending = store.sendMessage('你好');
        await flushPromises();
        expect(send).not.toHaveBeenCalled();
        resolve({ source: 'managed', models: [localModel] });
        await sending;

        expect(page.get('.model-trigger-label').text()).toBe('自动选择');
        expect(JSON.parse(localStorage.getItem('chat-book.agent-models.v1'))).toMatchObject({
            selection: null, mode: 'AUTO', effort: 'high', miniCpmEffort: 'low'
        });
        expect(send.mock.lastCall[1].modelSelection).toEqual({ mode: 'AUTO', effort: 'high' });
    });

    it('uses the same published name in the picker and the running hint while sending the ID', async () => {
        restoreModel(localModel.id, { source: 'managed', models: [localModel] });
        await openStudio('/creative/agent/11');
        expect(page.get('.model-trigger-label').text()).toBe(localModel.label);
        await store.sendMessage('你好');
        const { sessionId, requestId, modelSelection } = send.mock.lastCall[1];
        expect(modelSelection).toEqual({ providerId: 'openai', modelId: localModel.id, effort: 'low' });
        events.get('message.status')({ sessionId, requestId, phase: 'RUNNING', ...modelSelection, statusText: '正在调用模型…' });
        await flushPromises();
        expect(page.get('.streaming-hint').text()).toBe('正在调用 小砚（本地）…');
    });

    it('shows live thinking details before the assistant starts its answer', async () => {
        await openStudio('/creative/agent/11');
        await store.sendMessage('写一份贺辞吧');
        const { sessionId, requestId } = send.mock.lastCall[1];
        const item = { id: 'thinking:1', kind: 'thinking', title: '思考内容', status: 'running' };
        const activity = change => events.get('message.activity')({ sessionId, requestId, change });
        activity({ revision: 1, item: { ...item, title: '思考' } });
        activity({ revision: 2, item, delta: '片段一' });
        await flushPromises();
        expect(page.find('.streaming-hint').exists()).toBe(false);
        expect(page.get('.activity-summary').text()).toBe('正在思考…');
        await page.get('.activity-summary').trigger('click');
        expect(page.get('.message-activity').element.open).toBe(true);
        expect(page.get('.reasoning .activity-detail').text()).toBe('片段一');
        activity({ revision: 3, item, delta: '片段二' });
        await flushPromises();
        expect(page.get('.reasoning .activity-detail').text()).toBe('片段一片段二');
        expect(page.find('.streaming-message-renderer').exists()).toBe(false);

        activity({ revision: 4, item: { ...item, status: 'completed', detail: '片段一片段二' } });
        events.get('message.delta')({ sessionId, requestId, delta: '祝贺' });
        await flushPromises();
        expect(page.get('.activity-summary').text()).toBe('已完成思考');
        await vi.waitFor(() => expect(page.get('.streaming-message-renderer').text()).toBe('祝贺'));
    });

    it('opens and focuses workspace search from the rail without invoking site search', async () => {
        await openStudio('/creative/agent');
        await byLabel('收起二级导航').trigger('click');
        expect(page.get('#workspace-section-nav').isVisible()).toBe(false);
        await page.get('.workspace-rail [aria-label="搜索工作区和对话"]').trigger('click');
        await flushPromises();
        expect(page.get('#workspace-section-nav').isVisible()).toBe(true);
        expect(document.activeElement).toBe(page.get('.session-sidebar input[type="search"]').element);
    });

    it('mounts one session sidebar after returning from model settings', async () => {
        await openStudio('/creative/agent/41');
        await waitForEditor();
        await page.get('.message-composer textarea').setValue('帮我看看开头');
        await openModelSettings();
        await vi.waitFor(() => expect(page.get('.return-link').attributes('href')).toBe('/creative/agent/41'));
        expect(page.find('.session-sidebar').exists()).toBe(false);
        await page.get('.return-link').trigger('click');
        await waitForEditor();
        expect(page.findAll('#workspace-agent-sessions .session-sidebar')).toHaveLength(1);
        expect(byLabel('文章标题').element.value).toBe('已有文章');
        expect(page.get('.message-composer textarea').element.value).toBe('帮我看看开头');
    });

    it('returns from model settings to the original workspace without putting unsent text in the URL', async () => {
        await openStudio('/creative/agent?workspaceId=8');
        await page.get('.message-composer textarea').setValue('还没发出的主题');
        await openModelSettings();
        await vi.waitFor(() => expect(page.get('.return-link').attributes('href')).toBe('/creative/agent?workspaceId=8'));
        expect(router.currentRoute.value.fullPath).toBe('/creative/models');
        await page.get('.return-link').trigger('click');
        await flushPromises();
        expect(store.activeWorkspaceId).toBe(8);
        expect(store.messageDraft).toBe('还没发出的主题');
        expect(send).not.toHaveBeenCalled();
    });

    it('opens session history on the conversation on phones and keeps the manuscript ready to reveal', async () => {
        vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener() {}, removeEventListener() {} }));
        await openStudio('/creative/agent/41');
        expect(byLabel('写作画布').isVisible()).toBe(false);
        await byLabel('展开写作画布').trigger('click');
        expect((await waitForEditor()).isVisible()).toBe(true);
        expect(byLabel('文章标题').element.value).toBe('已有文章');
        await byLabel('隐藏写作画布').trigger('click');
        await byLabel('展开更多菜单').trigger('click');
        expect(page.get('#workspace-agent-sessions .new-chat').isVisible()).toBe(true);
        expect(page.find('[aria-label="选择文章"]').exists()).toBe(false);
        await page.get('#workspace-agent-sessions .new-chat').trigger('click');
        await flushPromises();
        expect(page.get('#workspace-section-nav').isVisible()).toBe(false);
    });

    it('leaves the next prompt visible on phones when a writing plan is saved', async () => {
        vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener() {}, removeEventListener() {} }));
        await openStudio('/creative/agent/11');
        request.post.mockResolvedValueOnce({ modelResult: { markdown: '## 写作提纲', version: 1 } });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'plan', tool: 'save_writing_plan' }, true);
        await flushPromises();
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(page.get('.message-composer textarea').element.value).toContain('生成首稿');
        expect(send.mock.calls.map(([type]) => type)).toEqual(['message.create']);
        expect(send.mock.lastCall[1]).toMatchObject({ toolResultApprovalId: 'plan' });
        expect(send.mock.lastCall[1]).not.toHaveProperty('content');
        await byLabel('展开写作画布').trigger('click');
        expect(tab('outline').attributes('aria-selected')).toBe('true');
        expect(page.get('.document-view').text()).toContain('写作提纲');
    });

    it('creates an empty workspace and starts a chat there without creating or choosing an article', async () => {
        await openStudio('/creative/agent');
        expect(page.find('.workspace-link').text()).toBe('日报');
        expect(page.text()).not.toContain('已有文章');
        await byLabel('新建工作区').trigger('click');
        const dialog = titleDialog();
        await dialog.get('input').setValue(' 周刊 ');
        request.post.mockResolvedValueOnce({ id: 9, title: '周刊' });
        await dialog.get('form').trigger('submit');
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/session/workspace/create', { title: '周刊' });
        expect(router.currentRoute.value.query).toEqual({ workspaceId: '9' });
        expect(store.activeWorkspace.title).toBe('周刊');
        expect(store.sessionId).toBeNull();
        expect(store.workspace.article).toBeNull();
        expect(page.get('.welcome-article').text()).toBe('周刊');
        expect(document.activeElement).toBe(byLabel('创作消息').element);
        request.post.mockResolvedValueOnce({ sessionId: 77, workspaceId: 9 });
        await store.sendMessage('选题讨论');
        expect(request.post).toHaveBeenLastCalledWith('/agent/session/create', { title: '选题讨论', workspaceId: 9 });
        expect(store.workspaceThreads[9].list[0]).toMatchObject({ id: 77, workspaceId: 9, articleId: null });
        expect(request.get.mock.calls.some(([url]) => url === '/agent/session/articles')).toBe(false);
        await store.openFreshSession();
        await flushPromises();
        expect(store.activeWorkspaceId).toBeNull();
        expect(store.targetArticleId).toBeNull();
    });

    it('renames and removes the current workspace without editing or deleting an article', async () => {
        await openStudio('/creative/agent?workspaceId=8');
        request.post.mockResolvedValueOnce({ id: 8, title: '每日简讯' });
        await store.saveWorkspace('每日简讯', 8);
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/session/workspace/rename',
            { workspaceId: 8, title: '每日简讯' });
        expect(store.activeWorkspace.title).toBe('每日简讯');
        request.delete.mockResolvedValueOnce(true);
        await store.deleteWorkspace(8);
        await flushPromises();
        expect(request.delete).toHaveBeenCalledExactlyOnceWith('/agent/session/workspace', { params: { workspaceId: 8 } });
        expect(store.activeWorkspaceId).toBeNull();
        expect(router.currentRoute.value.query).toEqual({});
    });

    it('keeps an unsaved canvas and the first message in place when its workspace is deleted', async () => {
        await openStudio('/creative/agent?workspaceId=8');
        await openBlankArticle();
        const editor = await waitForEditor();
        await byLabel('文章标题').setValue('还未保存');
        store.messageDraft = '还未发送';
        request.delete.mockResolvedValueOnce(true);
        await store.deleteWorkspace(8);
        await flushPromises();
        expect(store.activeWorkspaceId).toBeNull();
        expect(router.currentRoute.value.query).toEqual({});
        expect(store.messageDraft).toBe('还未发送');
        expect(byLabel('文章标题').element.value).toBe('还未保存');
        expect(page.get('.ProseMirror').element).toBe(editor.element);
        expect(request.post).not.toHaveBeenCalled();
        request.post.mockResolvedValueOnce({ sessionId: 77 });
        await store.sendMessage(store.messageDraft);
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/session/create', { title: '还未发送' });
    });

    it('moves an active conversation between a workspace and recent chats without changing its manuscript', async () => {
        await openStudio('/creative/agent/41');
        const body = await waitForEditor();
        await byLabel('文章标题').setValue('未保存');
        const usual = request.get.getMockImplementation();
        let folder = null;
        request.post.mockImplementation(async (url, data) => {
            if (url !== '/agent/session/move') throw new Error(url);
            folder = data.workspaceId;
            return true;
        });
        request.get.mockImplementation(async (url, opts) => {
            if (url !== '/agent/session/page') return usual(url, opts);
            const list = (opts.params.workspaceId ?? null) === folder
                ? [{ id: 41, title: '对话 41', articleId: 42, workspaceId: folder }] : [];
            return { list, total: list.length };
        });
        for (const id of [8, null]) {
            await byLabel('移动对话 对话 41').trigger('click');
            await flushPromises();
            const destinations = new DOMWrapper(document.querySelector('.destinations'));
            await destinations.findAll('button').find(btn => !btn.element.disabled).trigger('click');
            await flushPromises();
            expect(request.post).toHaveBeenLastCalledWith('/agent/session/move', { sessionId: 41, workspaceId: id });
            expect(store.activeWorkspaceId).toBe(id);
            expect(store.session.articleId).toBe(42);
            expect(page.get('.ProseMirror').element).toBe(body.element);
            expect(byLabel('文章标题').element.value).toBe('未保存');
        }
    });

    it('opens a blank article from the canvas instead of a separate article library', async () => {
        await openStudio('/creative/agent?workspaceId=8');
        expect(page.find('[aria-label="选择文章"]').exists()).toBe(false);
        expect(page.find('[aria-label^="重命名工作区"]').exists()).toBe(false);
        await openBlankArticle();
        await waitForEditor();
        expect(byLabel('文章标题').element.value).toBe('');
        expect(store.targetArticleId).toBeNull();
        expect(store.sessionId).toBeNull();
        expect(request.get.mock.calls.some(([url]) => url === '/agent/session/articles')).toBe(false);
        expect(request.post).not.toHaveBeenCalled();
    });

    it.each([false, true])('uses a saved canvas for the first message only when selected (%s)', async select => {
        await openStudio('/creative/agent?workspaceId=8');
        await openBlankArticle();
        const editor = await waitForEditor();
        store.messageDraft = '讨论选题';
        await byLabel('文章标题').setValue('单独保存的草稿');
        request.post.mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 1 });
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(router.currentRoute.value.query).toEqual({ workspaceId: '8' });
        expect(store.targetArticleId).toBeNull();
        if (select) {
            await page.get('.workspace-notice button').trigger('click');
            await flushPromises();
            expect(router.currentRoute.value.query).toEqual({ workspaceId: '8', articleId: '32' });
        }
        expect(store.messageDraft).toBe('讨论选题');
        expect(store.sessionId).toBeNull();
        expect(page.get('.ProseMirror').element).toBe(editor.element);
        const target = select ? { articleId: 32 } : {};
        request.post.mockResolvedValueOnce({ sessionId: 77, workspaceId: 8, ...target });
        await store.sendMessage('讨论选题');
        expect(request.post).toHaveBeenLastCalledWith('/agent/session/create', { title: '讨论选题', workspaceId: 8, ...target });
        expect(store.targetArticleId).toBe(select ? 32 : null);
        expect(request.post).toHaveBeenCalledTimes(2);
    });

    it('keeps the original conversation independent after an untitled autosave and the next message', async () => {
        await openStudio('/creative/agent/11');
        await openBlankArticle();
        await waitForEditor();
        request.post.mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 1 });
        vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
        try {
            page.getComponent(RichTextEditor).props('editor').commands.insertContent('只写正文');
            await vi.advanceTimersByTimeAsync(2000);
            await flushPromises();
        } finally {
            vi.useRealTimers();
        }
        expect(store.workspace.article.articleId).toBe(32);
        expect(store.targetArticleId).toBeNull();
        await store.sendMessage('继续讨论');
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/saveDraft', expect.objectContaining({ title: '' }));
        expect(store.workspaceThreads).toEqual({});
        expect(store.activeWorkspaceId).toBeNull();
        expect(send).toHaveBeenCalledWith('message.create', expect.objectContaining({ sessionId: 11 }));
    });

    it('starts a conversation from an existing article and binds only on first send', async () => {
        await openStudio('/creative/agent?articleId=42');
        await waitForEditor();
        expect(store.targetArticleId).toBe(42);
        expect(store.sessionId).toBeNull();
        await byLabel('隐藏写作画布').trigger('click');
        expect(page.get('.welcome-article').text()).toBe('已有文章');
        expect(page.find('.chat-welcome p').exists()).toBe(false);
        expect(request.post).not.toHaveBeenCalled();
        request.post.mockResolvedValueOnce({ sessionId: 17, articleId: 42 });
        const input = byLabel('创作消息');
        await input.setValue('帮我改改开头');
        await input.trigger('keydown', { key: 'Enter' });
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/session/create', { title: '帮我改改开头', articleId: 42 });
        expect(page.find('.chat-welcome').exists()).toBe(false);
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(store.sessionHistory[0].id).toBe(17);
    });

    it('edits the article title in place while keeping the workspace and session', async () => {
        await openStudio('/creative/agent/41');
        const body = await waitForEditor();
        expect(byLabel('文章标题').attributes('maxlength')).toBe('48');
        await byLabel('文章标题').setValue('新标题');
        request.post.mockResolvedValueOnce({ articleId: 42, status: 0, currentVersionNo: 4 });
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/saveDraft',
            expect.objectContaining({ title: '新标题' }));
        expect(store.sessionId).toBe(41);
        expect(store.workspaces[0].title).toBe('日报');
        expect(page.get('.ProseMirror').element).toBe(body.element);
    });

    it('validates empty workspace names and keeps the name available on failure', async () => {
        await openStudio('/creative/agent');
        await byLabel('新建工作区').trigger('click');
        const modal = titleDialog();
        const input = modal.get('input');
        expect(input.attributes('maxlength')).toBe('48');
        await input.setValue('   ');
        expect(modal.get('[type="submit"]').element.disabled).toBe(true);
        await modal.get('form').trigger('submit');
        expect(request.post).not.toHaveBeenCalled();
        await input.setValue(' 开发周刊 ');
        request.post.mockRejectedValueOnce(new Error('名称已被使用'));
        await modal.get('form').trigger('submit');
        await flushPromises();
        expect(modal.get('[role="alert"]').text()).toBe('名称已被使用');
        expect(input.element.value).toBe(' 开发周刊 ');
        await modal.get('form [type="button"]').trigger('click');
    });

    it('uses only the server binding for conversation URLs, even with a conflicting article query', async () => {
        await openStudio('/creative/agent/11?articleId=42&workspaceId=8');
        expect(store.targetArticleId).toBeNull();
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(request.get.mock.calls.some(([url]) => url === '/article/query')).toBe(false);
        await store.openSessionHistory({ id: 41, articleId: 42 });
        await waitForEditor();
        expect(store.targetArticleId).toBe(42);
        expect(store.sessionHistory.map(item => item.id)).toEqual([41, 43]);
        expect(store.activeWorkspaceId).toBeNull();
    });

    it('shares the live editor across sibling threads and a new thread without sharing messages', async () => {
        await openStudio('/creative/agent/41');
        const body = await waitForEditor();
        await byLabel('文章标题').setValue('保留未保存的标题');
        store.messageDraft = '第一个对话的输入';
        await store.openSessionHistory({ id: 43, articleId: 42 });
        await flushPromises();
        expect(store.sessionId).toBe(43);
        expect(store.messageDraft).toBe('');
        expect(page.get('.ProseMirror').element).toBe(body.element);
        expect(byLabel('文章标题').element.value).toBe('保留未保存的标题');
        await router.push('/creative/agent?articleId=42');
        await flushPromises();
        expect(store.sessionId).toBeNull();
        expect(router.currentRoute.value.query.articleId).toBe('42');
        await byLabel('隐藏写作画布').trigger('click');
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(page.get('.welcome-article').text()).toBe('已有文章');
        expect(byLabel('创作消息').element.value).toBe('');
        await byLabel('展开写作画布').trigger('click');
        expect(byLabel('写作画布').isVisible()).toBe(true);
        expect(byLabel('文章标题').element.value).toBe('保留未保存的标题');
        expect(page.get('.ProseMirror').element).toBe(body.element);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('keeps a saved canvas independent until the author chooses to use it, without moving the chat', async () => {
        await openStudio('/creative/agent/11');
        await openBlankArticle();
        await waitForEditor();
        await byLabel('文章标题').setValue('清晨');
        expect(request.post).not.toHaveBeenCalled();
        const result = { articleId: 32, status: 0, currentVersionNo: 1 };
        request.post.mockResolvedValueOnce(result)
            .mockResolvedValueOnce({ articleId: 32, title: '清晨', versionNo: 1, tools: [] });
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(store.session.articleId).toBeNull();
        expect(store.targetArticleId).toBeNull();
        await page.get('.workspace-notice button').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenCalledWith('/agent/session/bind', { sessionId: 11, articleId: 32 });
        expect(store.session.articleId).toBe(32);
        expect(store.sessionHistory[0].id).toBe(11);
        expect(store.workspaceThreads).toEqual({});
        expect(router.currentRoute.value.path).toBe('/creative/agent/11');
        request.post.mockResolvedValueOnce({ ...result, currentVersionNo: 2 });
        await byLabel('文章标题').setValue('江边的清晨');
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(request.post.mock.calls.filter(([url]) => url === '/agent/session/bind')).toHaveLength(1);
    });

    it.each(['ctrlKey', 'metaKey'])('saves the visible article from chat with %s+S only when editing is available', async modifier => {
        await openStudio('/creative/agent/11');
        await openBlankArticle();
        await waitForEditor();
        await byLabel('文章标题').setValue('键盘保存');
        const composer = byLabel('创作消息');
        await composer.setValue('保留我还没发的问题');
        const pressSave = (extra = {}) => composer.element.dispatchEvent(new KeyboardEvent('keydown', {
            key: 's', [modifier]: true, bubbles: true, cancelable: true, ...extra
        }));
        expect(pressSave({ isComposing: true })).toBe(true);
        await byLabel('新建页签').trigger('click');
        await byLabel('打开大纲').trigger('click');
        expect(pressSave()).toBe(true);
        await tab('article').trigger('click');
        await byLabel('隐藏写作画布').trigger('click');
        expect(pressSave()).toBe(true);
        expect(request.post).not.toHaveBeenCalled();
        await byLabel('展开写作画布').trigger('click');
        request.post.mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 1 });
        expect(pressSave()).toBe(false);
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/saveDraft', expect.objectContaining({ title: '键盘保存' }));
        expect(composer.element.value).toBe('保留我还没发的问题');
        expect(send).not.toHaveBeenCalled();

        request.post.mockClear().mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 2 });
        await byLabel('文章标题').setValue('编辑器内保存');
        await byLabel('文章标题').trigger('keydown', { key: 's', [modifier]: true });
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/saveDraft', expect.objectContaining({ title: '编辑器内保存' }));
    });

    it.each([[1, '待审核'], [2, '已发布']])('keeps article status %i in the title bar without an empty toolbar', async (status, label) => {
        const get = request.get.getMockImplementation();
        request.get.mockImplementation(async (url, config) => {
            const result = await get(url, config);
            if (url === '/article/query') result.status = status;
            return result;
        });
        await openStudio('/creative/agent/41');
        await waitForEditor();
        expect(page.find('.format-row').exists()).toBe(false);
        const meta = page.get('.canvas-titlebar [aria-label="文章状态"]');
        expect(meta.get('[role="status"]').text()).toBe(label);
        expect(meta.text()).toContain('v3');
        expect(meta.text()).toContain('7 字');
        expect(page.get('.canvas-titlebar').text().includes('撤回并编辑')).toBe(status === 2);
        const save = new KeyboardEvent('keydown', { key: 's', ctrlKey: true, bubbles: true, cancelable: true });
        expect(byLabel('创作消息').element.dispatchEvent(save)).toBe(true);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('saves a new article without fabricating a conversation and updates the refresh URL', async () => {
        await openStudio('/creative/agent?articleId=new');
        const body = await waitForEditor();
        await byLabel('文章标题').setValue('只写作');
        request.post.mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 1 });
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(router.currentRoute.value.query.articleId).toBe('32');
        expect(store.sessionId).toBeNull();
        expect(page.get('.ProseMirror').element).toBe(body.element);
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(request.post).toHaveBeenCalledWith('/article/saveDraft', expect.objectContaining({ title: '只写作' }));
    });

    it('returns from settings to the article just saved on departure instead of another blank draft', async () => {
        await openStudio('/creative/agent?articleId=new');
        await waitForEditor();
        await byLabel('文章标题').setValue('刚保存的文章');
        vi.spyOn(feedback, 'confirmAction').mockResolvedValueOnce('confirm');
        request.post.mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 1 });
        await openModelSettings();
        await vi.waitFor(() => expect(page.get('.return-link').attributes('href')).toBe('/creative/agent?articleId=32'));
        expect(request.post).toHaveBeenCalledTimes(1);
    });

    it('continues to the selected chat after choosing save and leave for a new article', async () => {
        await openStudio('/creative/agent?articleId=new');
        await waitForEditor();
        await byLabel('文章标题').setValue('独立文章');
        vi.spyOn(feedback, 'confirmAction').mockResolvedValueOnce('confirm');
        request.post.mockResolvedValueOnce({ articleId: 32, status: 0, currentVersionNo: 1 });
        await store.openSessionHistory(11);
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/saveDraft', expect.objectContaining({ title: '独立文章' }));
        expect(router.currentRoute.value.path).toBe('/creative/agent/11');
        expect(store.targetArticleId).toBeNull();
    });

    it('keeps the editor visible when leaving for another article chat is cancelled', async () => {
        await openStudio('/creative/agent?articleId=new');
        await waitForEditor();
        await byLabel('文章标题').setValue('还在写的草稿');
        vi.spyOn(feedback, 'confirmAction').mockRejectedValueOnce('close');
        await router.push('/creative/agent?articleId=42');
        await flushPromises();
        expect(router.currentRoute.value.query.articleId).toBe('new');
        expect(byLabel('写作画布').isVisible()).toBe(true);
        expect(byLabel('文章标题').element.value).toBe('还在写的草稿');
        expect(request.post).not.toHaveBeenCalled();
    });

    it('makes a saved writing plan available on demand without opening the workspace for chat', async () => {
        await openStudio('/creative/agent/11');
        store.applyWritingNotebook({ mode: 'CHAT', planVersion: 2,
            plan: { goal: '城市骑行', materials: ['# 城市骑行\n\n沿江路线'] } });
        await flushPromises();
        expect(byLabel('写作画布').isVisible()).toBe(false);
        await byLabel('展开写作画布').trigger('click');
        expect(byLabel('打开大纲').text()).toContain('写作计划 v2');
        await byLabel('打开大纲').trigger('click');
        expect(page.get('.document-view').text()).toContain('沿江路线');
        expect(page.findComponent(RichTextEditor).exists()).toBe(false);
        await byLabel('新建页签').trigger('click');
        await byLabel('打开文章').trigger('click');
        expect((await waitForEditor()).text()).toBe('');
        expect(send).not.toHaveBeenCalled();
    });

    function mockEditorRanges() {
        // ProseMirror scrolls to the inserted text. jsdom has no layout for DOM ranges.
        const createRange = document.createRange.bind(document);
        vi.spyOn(document, 'createRange').mockImplementation(() => Object.assign(createRange(), {
            getClientRects: () => [], getBoundingClientRect: () => new DOMRect()
        }));
    }

    it('appends a selected reply to the hidden draft without replacing its existing text', async () => {
        mockEditorRanges();
        await openStudio('/creative/agent/41?articleId=99');
        const body = await waitForEditor();
        await byLabel('隐藏写作画布').trigger('click');
        await store.sendMessage('帮我续写');
        await completeReply('## 第二节\n\n新的段落');
        expect(byLabel('写作画布').isVisible()).toBe(false);

        await byLabel('追加到正文').trigger('click');
        expect(body.isVisible()).toBe(true);
        expect(body.findAll('h2, p').map(node => node.text())).toEqual(['第一节', '正文内容', '第二节', '新的段落']);
        expect(byLabel('文章标题').element.value).toBe('已有文章');
    });

    async function openPublicationReview(authorTags) {
        const get = request.get.getMockImplementation();
        const proposal = { tool: 'publish_article_draft', title: '提交发布', approvalId: 'pub', sessionId: 41,
            article: { articleId: 42, title: '已有文章' }, draftVersion: 3 };
        request.get.mockImplementation(async (url, config) => {
            if (url === '/agent/tools/available') return true;
            const result = await get(url, config);
            if (url === '/agent/session/detail') {
                result.workspace.tools = [{ id: proposal.tool, title: proposal.title }];
                result.messages = [{ id: 2, role: 'ASSISTANT', messageType: 'tool_approval', payload: proposal }];
            }
            if (url === '/article/query') Object.assign(result, { authorTags, contentType: 2, abstractText: '摘要示例' });
            return result;
        });
        await openStudio('/creative/agent/41');
        await waitForEditor();
        await flushPromises();
        await page.get('.approval-actions .is-primary').trigger('click');
        await flushPromises();
        return new DOMWrapper(document.querySelector('.publication-review[open]'));
    }

    it('reviews a saved publication before approval and blocks stale versions inside the drawer', async () => {
        const review = await openPublicationReview(['数据库']);
        expect(review.text()).toContain('已有文章 · v3');
        expect(review.text()).toContain('数据库');
        expect(review.text()).toContain('摘要示例');
        expect(review.text()).toContain('未分类');
        expect(request.post).not.toHaveBeenCalled();
        const submit = review.get('.drawer-footer .is-primary');
        store.workspaceContext.versionNo = 4;
        await flushPromises();
        expect(submit.element.disabled).toBe(true);
        expect(review.get('[role="alert"]').text()).toContain('版本已变化');
        store.workspaceContext.versionNo = 3;
        await flushPromises();
        request.post.mockResolvedValueOnce({ modelResult: { articleId: 42, status: 'PENDING_REVIEW' } });
        await submit.trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/tools/decision',
            { sessionId: 41, approvalId: 'pub', approved: true, finalConfirmation: false }, expect.anything());
        expect(document.querySelector('.publication-review[open]')).toBeNull();
    });

    it('lets the author complete missing publication metadata without approving the saved version', async () => {
        const review = await openPublicationReview([]);
        expect(review.get('.drawer-footer .is-primary').element.disabled).toBe(true);
        await review.get('.ui-overlay__body button').trigger('click');
        await flushPromises();
        expect(document.querySelector('.publication-review[open]')).toBeNull();
        const dialog = new DOMWrapper(document.querySelector('.publish-drawer[open]'));
        expect(dialog.get('textarea').element.value).toBe('摘要示例');
        await dialog.get('[aria-label="关闭"]').trigger('click');
        expect(request.post).not.toHaveBeenCalled();
    });

    it('keeps a single review action and preserves the selected types, tags and summary on return', async () => {
        await openStudio('/creative/agent?articleId=42');
        await waitForEditor();
        await byLabel('发布文章').trigger('click');
        await flushPromises();
        const dialog = new DOMWrapper(document.querySelector('.publish-drawer[open]'));
        const action = label => dialog.findAll('button').find(button => button.text() === label);
        const choice = label => dialog.findAll('.publish-options label').find(item => item.text() === label).get('input');
        expect(dialog.text()).not.toMatch(/后台映射|自动保存|审核通过后公开|选填/);
        expect(dialog.get('.tag-count').text()).toBe('0/5');
        expect(action('提交审核').element.disabled).toBe(true);
        const tag = dialog.get('[aria-label="作者标签"]');
        await tag.setValue('HTTP');
        await tag.trigger('keydown', { key: 'Enter' });
        await flushPromises();
        expect(dialog.get('.tag-count').text()).toBe('1/5');
        expect(tag.attributes('placeholder')).toBe('');
        await choice('翻译').setValue(true);
        await choice('实战/项目').setValue(true);
        await choice('个人观点').setValue(true);
        expect(choice('翻译').element.checked).toBe(true);
        expect(choice('学习/教程').element.checked).toBe(false);
        expect(dialog.findAll('button.is-primary')).toHaveLength(1);
        expect(dialog.get('textarea[aria-label="文章摘要"]').attributes('maxlength')).toBe('255');
        let finish;
        request.post.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
        await dialog.get('[aria-label="AI 提取摘要"]').trigger('click');
        expect(action('提交审核').element.disabled).toBe(true);
        finish({ summary: '第一节简介' });
        await flushPromises();
        expect(dialog.get('textarea').element.value).toBe('第一节简介');
        expect(action('提交审核').element.disabled).toBe(false);
        expect(dialog.get('.ui-select__chip').text()).toContain('HTTP');
        await action('返回画布').trigger('click');
        expect(request.post.mock.calls.map(([url]) => url)).toEqual(['/agent/draft/summary']);
        expect(page.find('.canvas-meta button').exists()).toBe(false);
        expect(page.find('.summary textarea').exists()).toBe(false);
        await byLabel('发布文章').trigger('click');
        await flushPromises();
        const reopened = new DOMWrapper(document.querySelector('.publish-drawer[open]'));
        expect(reopened.get('[aria-label="文章摘要"]').element.value).toBe('第一节简介');
        expect(reopened.get('input[value="TRANSLATION"]').element.checked).toBe(true);
        expect(reopened.get('input[name="content-type"][value="1"]').element.checked).toBe(true);
        expect(reopened.get('.tag-count').text()).toBe('1/5');
        expect(reopened.find('input[type="file"]').exists()).toBe(false);
        expect(reopened.text()).not.toContain('封面');
        request.post.mockClear().mockResolvedValueOnce({ articleId: 42, status: 1, currentVersionNo: 4 });
        await reopened.get('.drawer-footer .is-primary').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/publish', expect.objectContaining({
            id: 42, currentVersionNo: 3, articleType: 'TRANSLATION', contentType: 1,
            authorTags: ['HTTP'], creationStatements: ['PERSONAL_VIEW'], abstractText: '第一节简介'
        }));
        expect(page.get('.canvas-titlebar .submitted').text()).toContain('待审核');
        expect(page.get('.canvas-titlebar .canvas-meta').text()).toContain('v4');
        expect(page.find('.format-row').exists()).toBe(false);
    });

    it('applies each canvas format to the selection and keeps a working undo/redo history', async () => {
        mockEditorRanges();
        await openStudio('/creative/agent?articleId=42');
        const body = await waitForEditor();
        const editor = page.getComponent(RichTextEditor).props('editor');
        const click = async label => {
            const button = byLabel(label);
            await vi.waitFor(() => expect(button.element.disabled, label).toBe(false));
            await button.trigger('mousedown');
            await button.trigger('click');
        };
        for (const [label, selector] of [['加粗', 'strong'], ['斜体', 'em'],
            ['下划线', 'u'], ['删除线', 's'], ['无序列表', 'ul'], ['有序列表', 'ol'], ['引用', 'blockquote']]) {
            selectBodyText();
            await click(label);
            expect(body.findAll(selector).some(node => node.text() === '正文内容'), label).toBe(true);
            await click(label);
            expect(body.findAll(selector).some(node => node.text() === '正文内容'), label).toBe(false);
        }
        selectBodyText();
        await click('加粗');
        await click('撤销');
        expect(body.find('strong').exists()).toBe(false);
        await click('重做');
        expect(body.get('strong').text()).toBe('正文内容');
        function selectBodyText() {
            editor.state.doc.descendants((node, pos) => {
                if (node.isText && node.text === '正文内容') editor.commands.setTextSelection({ from: pos, to: pos + node.nodeSize });
            });
        }
    });

    it('switches the editor into read-only preview and back without losing changes', async () => {
        await openStudio('/creative/agent?articleId=42');
        const body = await waitForEditor();
        page.getComponent(RichTextEditor).props('editor').commands.insertContent('尚未保存');
        await byLabel('预览文章').trigger('click');
        expect(page.find('.format-row').exists()).toBe(false);
        expect(page.get('.canvas-titlebar .canvas-meta').text()).toContain('11 字');
        expect(body.attributes('contenteditable')).toBe('false');
        expect(body.text()).toContain('尚未保存');

        await byLabel('返回编辑').trigger('click');
        expect(page.get('.format-row [aria-label="正文格式"]').isVisible()).toBe(true);
        expect(page.findAll('[aria-label="文章状态"]')).toHaveLength(1);
        expect(body.attributes('contenteditable')).toBe('true');
        expect(body.text()).toContain('尚未保存');
    });

    it('keeps a blank canvas and unsaved edits in place through hide, full view and plan switches', async () => {
        await openStudio('/creative/agent/11');
        await openBlankArticle();
        const body = await waitForEditor();
        expect(byLabel('文章标题').element.value).toBe('');
        expect(body.text()).toBe('');
        await byLabel('文章标题').setValue('我的文章');
        page.getComponent(RichTextEditor).props('editor').commands.insertContent('写到这里');
        await byLabel('进入完整视图').trigger('click');
        expect(page.get('.app-layout').classes()).toContain('full-workspace');
        await byLabel('退出完整视图').trigger('click');
        expect(page.get('.app-layout').classes()).not.toContain('full-workspace');
        await byLabel('隐藏写作画布').trigger('click');
        expect(byLabel('写作画布').isVisible()).toBe(false);
        await byLabel('展开写作画布').trigger('click');
        expect(byLabel('文章标题').element.value).toBe('我的文章');

        request.post.mockResolvedValueOnce({ modelResult: { markdown: '## 计划内容', version: 2 } });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'plan', tool: 'read_writing_plan' }, true);
        expect(page.get('.document-view').text()).toContain('计划内容');
        expect(body.isVisible()).toBe(false);
        expect(byLabel('正文格式').isVisible()).toBe(false);
        expect(tab('outline').attributes('aria-selected')).toBe('true');
        await tab('article').trigger('click');
        expect(body.isVisible()).toBe(true);
        expect(body.text()).toBe('写到这里');
        expect(router.currentRoute.value.fullPath).toBe('/creative/agent/11');
    });

    it('loads an article independently and preserves edits when a first message starts a session', async () => {
        await openStudio('/creative/agent?articleId=42');
        const body = await waitForEditor();
        expect(request.get).toHaveBeenCalledWith('/article/query', { params: { id: 42 } });
        expect(byLabel('文章标题').element.value).toBe('已有文章');
        expect(body.get('h2').text()).toBe('第一节');
        expect(body.text()).toContain('正文内容');
        expect(page.get('.workspace-bar').text()).toContain('大纲文章');
        expect(page.get('.format-row .tiptap-toolbar').isVisible()).toBe(true);
        expect(byLabel('文章状态').text()).toContain('v3');
        const toggle = page.get('.canvas-titlebar > button:last-child');
        expect(toggle.attributes('aria-label')).toBe('隐藏大纲');
        await toggle.trigger('click');
        expect(byLabel('文章大纲').isVisible()).toBe(false);
        expect(byLabel('写作画布').isVisible()).toBe(true);
        await byLabel('显示大纲').trigger('click');
        expect(byLabel('文章大纲').isVisible()).toBe(true);
        expect(store.sessionId).toBeNull();
        expect(send).not.toHaveBeenCalled();

        await byLabel('文章标题').setValue('暂未保存的标题');
        request.post.mockResolvedValueOnce({ sessionId: 17, articleId: 42 });
        await store.sendMessage('你好');
        expect(request.post).toHaveBeenCalledWith('/agent/session/create', { title: '你好', articleId: 42 });
        expect(store.workspaceThreads).toEqual({});
        expect(store.sessionHistory[0].id).toBe(17);
        expect(router.currentRoute.value.params.sessionId).toBe('17');
        expect(router.currentRoute.value.query).not.toHaveProperty('articleId');
        expect(byLabel('文章标题').element.value).toBe('暂未保存的标题');
        expect(page.get('.ProseMirror').element).toBe(body.element);
    });

    it('previews a generated draft, opens its editable article and keeps it out of the next chat', async () => {
        await openStudio('/creative/agent/11');
        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        const run = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        events.get('artifact.delta')({ ...run, chunk: '{"title":"文章预览","content":"正在写作' });
        await flushPromises();
        expect(byLabel('写作画布').isVisible()).toBe(true);
        expect(page.get('.document-view').text()).toContain('正在写作');

        events.get('artifact.completed')({ ...run, finalArtifact: { articleId: 42, draftId: 91, versionNo: 3 } });
        const body = await waitForEditor();
        expect(store.targetArticleId).toBe(42);
        expect(store.messageDraft).toContain('首稿的开头');
        expect(store.sessionHistory[0].id).toBe(11);
        expect(store.workspaceThreads).toEqual({});
        expect(body.attributes('contenteditable')).toBe('true');
        expect(body.text()).toContain('正文内容');
        expect(router.currentRoute.value.fullPath).toBe('/creative/agent/11');

        await router.push('/creative/agent/12');
        await flushPromises();
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(store.messageDraft).toBe('');
        await openBlankArticle();
        expect((await waitForEditor()).text()).toBe('');
        expect(byLabel('文章标题').element.value).toBe('');
    });

    it('opens a lightweight start page and returns focus when the last tab closes', async () => {
        await openStudio('/creative/agent');
        await byLabel('展开写作画布').trigger('click');
        expect(tab('new').attributes('aria-selected')).toBe('true');
        expect(byLabel('打开文章').text()).toContain('空白文章');
        await byLabel('打开大纲').trigger('click');
        expect(page.get('.no-headings').text()).toContain('正文中的标题会显示在这里');
        expect(store.workspace.article).toBeNull();
        await tab('outline').trigger('keydown', { key: 'Delete' });
        expect(document.activeElement).toBe(tab('new').element);
        await byLabel('关闭新页签').trigger('click');
        expect(byLabel('写作画布').isVisible()).toBe(false);
        expect(document.activeElement).toBe(byLabel('展开写作画布').element);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('uses the live editor for chapter previews and jumps after closing and reopening a tab', async () => {
        await openStudio('/creative/agent?articleId=42');
        const body = await waitForEditor();
        const editor = page.getComponent(RichTextEditor).props('editor');
        editor.commands.insertContentAt(editor.state.doc.content.size, '<h3>第一节</h3><p>补充说明</p>');
        await byLabel('新建页签').trigger('click');
        expect(byLabel('打开大纲').text()).toContain('2 个章节');
        await tab('new').trigger('keydown', { key: 'Home' });
        expect(document.activeElement).toBe(tab('outline').element);
        await tab('outline').trigger('keydown', { key: 'ArrowRight' });
        expect(document.activeElement).toBe(tab('article').element);
        await tab('article').trigger('keydown', { key: 'Delete' });
        expect(document.activeElement).toBe(tab('new').element);
        await byLabel('打开大纲').trigger('click');
        expect(page.findAll('.chapter').map(link => link.text())).toEqual(['01第一节正文内容', '02第一节补充说明']);
        expect(body.isVisible()).toBe(false);
        await page.get('.chapter.nested').trigger('click');
        expect(page.get('.ProseMirror').element).toBe(body.element);
        expect(body.isVisible()).toBe(true);
        expect(page.get('.toc-item.active').classes()).toContain('level-3');
        expect(editor.commands.undo()).toBe(true);
        expect(body.text()).not.toContain('补充说明');
        expect(request.post).not.toHaveBeenCalled();
    });
});
