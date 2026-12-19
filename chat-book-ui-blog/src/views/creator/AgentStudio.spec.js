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
vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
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
            if (url === '/agent/session/page' && params.articleId === 42) return {
                list: [41, 43].map(id => ({ id, title: '对话 ' + id, articleId: 42 })), total: 2
            };
            if (url === '/agent/session/page') return { list: [], total: 0 };
            if (url === '/agent/session/workspaces') return {
                list: [{ articleId: 42, title: '已有文章', status: 'DRAFT' }], total: 1
            };
            if (url === '/agent/models/providers') return { providers: [] };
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
        expect(byLabel('写作工作区').isVisible()).toBe(false);
        request.post.mockResolvedValueOnce({ sessionId: 11 });
        const input = page.get('.message-composer textarea');
        await input.setValue('你好');
        await input.trigger('keydown', { key: 'Enter' });
        await flushPromises();

        expect(router.currentRoute.value.path).toBe('/creative/agent/11');
        expect(send).toHaveBeenCalledWith('message.create', expect.objectContaining({ content: '你好' }));
        await completeReply('你好！');
        expect(byLabel('写作工作区').isVisible()).toBe(false);
        expect(page.findComponent(RichTextEditor).exists()).toBe(false);
        expect([...request.get.mock.calls, ...request.post.mock.calls].some(([url]) => url.startsWith('/article/'))).toBe(false);
    });

    it('creates a named empty draft once, then opens it independently from the previous chat', async () => {
        await openStudio('/creative/agent/11');
        await byLabel('新建文章').trigger('click');
        const modal = titleDialog();
        const input = modal.get('input');
        expect(input.attributes('maxlength')).toBe('48');
        await input.setValue('   ');
        expect(modal.get('[type="submit"]').element.disabled).toBe(true);
        await modal.get('form').trigger('submit');
        expect(request.post).not.toHaveBeenCalled();
        await input.setValue(' 清晨 ');
        const pending = Promise.withResolvers();
        request.post.mockReturnValueOnce(pending.promise);
        await modal.get('form').trigger('submit');
        await modal.get('form').trigger('submit');
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/saveDraft', expect.objectContaining({
            title: '清晨', content: '', contentFormat: 'HTML'
        }));
        pending.resolve({ articleId: 32, status: 0, currentVersionNo: 1 });
        await flushPromises();
        await waitForEditor();
        expect(router.currentRoute.value.query.articleId).toBe('32');
        expect(store.sessionId).toBeNull();
        expect(store.workspaceArticles[0]).toMatchObject({ articleId: 32, title: '清晨' });
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(document.querySelector('.workspace-title-dialog')).toBeNull();
    });

    it('renames without losing the open editor or changing the active conversation', async () => {
        await openStudio('/creative/agent/41');
        const body = await waitForEditor();
        await byLabel('重命名文章 已有文章').trigger('click');
        const modal = titleDialog();
        expect(modal.get('input').element.value).toBe('已有文章');
        expect(modal.get('[type="submit"]').element.disabled).toBe(true);
        await modal.get('input').setValue('新标题');
        request.post.mockResolvedValueOnce({ articleId: 42, status: 0, currentVersionNo: 4 });
        await modal.get('form').trigger('submit');
        await flushPromises();
        expect(request.post).toHaveBeenCalledExactlyOnceWith('/article/rename', {
            articleId: 42, title: '新标题', originalTitle: '已有文章', currentVersionNo: 3
        });
        expect(store.sessionId).toBe(41);
        expect(store.workspaceArticles[0].title).toBe('新标题');
        expect(byLabel('文章标题').element.value).toBe('新标题');
        expect(page.get('.ProseMirror').element).toBe(body.element);
        expect(store.workspace.article.versionNo).toBe(4);
        expect(store.workspace.article.dirty).toBe(false);
    });

    it('renames another workspace in place and keeps the user input on failure', async () => {
        await openStudio('/creative/agent/11');
        await byLabel('新建文章').trigger('click');
        await titleDialog().get('form [type="button"]').trigger('click');
        expect(request.post).not.toHaveBeenCalled();
        await byLabel('重命名文章 已有文章').trigger('click');
        const modal = titleDialog();
        await modal.get('input').setValue(' 改名 ');
        request.post.mockRejectedValueOnce(new Error('标题已变更'));
        await modal.get('form').trigger('submit');
        await flushPromises();
        expect(modal.get('[role="alert"]').text()).toBe('标题已变更');
        expect(modal.get('input').element.value).toBe(' 改名 ');
        expect(store.workspaceArticles[0].title).toBe('已有文章');
        request.post.mockResolvedValueOnce({ articleId: 42, status: 0, currentVersionNo: 4 });
        await modal.get('form').trigger('submit');
        await flushPromises();
        expect(request.post).toHaveBeenLastCalledWith('/article/rename', {
            articleId: 42, title: '改名', originalTitle: '已有文章'
        });
        expect(store.workspaceArticles[0].title).toBe('改名');
        expect(store.sessionId).toBe(11);
        expect(store.workspace.visible).toBe(false);
    });

    it('uses only the server binding for conversation URLs, even with a conflicting article query', async () => {
        await openStudio('/creative/agent/11?articleId=42');
        expect(store.workspaceArticleId).toBeNull();
        expect(byLabel('写作工作区').isVisible()).toBe(false);
        expect(request.get.mock.calls.some(([url]) => url === '/article/query')).toBe(false);
        await store.openSessionHistory({ id: 41, articleId: 42 });
        await waitForEditor();
        expect(store.workspaceArticleId).toBe(42);
        expect(store.workspaceThreads[42].list.map(item => item.id)).toEqual([41, 43]);
        expect(store.sessionHistory).toEqual([]);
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
        await store.openArticleWorkspace(42);
        await flushPromises();
        expect(store.sessionId).toBeNull();
        expect(router.currentRoute.value.query.articleId).toBe('42');
        expect(byLabel('文章标题').element.value).toBe('保留未保存的标题');
        expect(page.get('.ProseMirror').element).toBe(body.element);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('moves a chat to the new article exactly once, only after a successful first save', async () => {
        await openStudio('/creative/agent/11');
        await byLabel('展开写作工作区').trigger('click');
        await waitForEditor();
        await byLabel('文章标题').setValue('清晨');
        expect(request.post).not.toHaveBeenCalled();
        const result = { articleId: 32, status: 0, currentVersionNo: 1 };
        request.post.mockResolvedValueOnce(result)
            .mockResolvedValueOnce({ articleId: 32, title: '清晨', versionNo: 1, tools: [] });
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(request.post).toHaveBeenCalledWith('/agent/session/bind', { sessionId: 11, articleId: 32 });
        expect(store.session.articleId).toBe(32);
        expect(store.sessionHistory).toHaveLength(0);
        expect(store.workspaceThreads[32].list.map(item => item.id)).toEqual([11]);
        expect(router.currentRoute.value.path).toBe('/creative/agent/11');
        request.post.mockResolvedValueOnce({ ...result, currentVersionNo: 2 });
        await byLabel('文章标题').setValue('江边的清晨');
        await byLabel('保存草稿').trigger('click');
        await flushPromises();
        expect(request.post.mock.calls.filter(([url]) => url === '/agent/session/bind')).toHaveLength(1);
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
        expect(store.workspaceArticleId).toBeNull();
    });

    it('makes a saved writing plan available on demand without opening the workspace for chat', async () => {
        await openStudio('/creative/agent/11');
        store.applyWritingNotebook({ mode: 'CHAT', planVersion: 2,
            plan: { goal: '城市骑行', materials: ['# 城市骑行\n\n沿江路线'] } });
        await flushPromises();
        expect(byLabel('写作工作区').isVisible()).toBe(false);
        await byLabel('展开写作工作区').trigger('click');
        await byLabel('查看写作计划').trigger('click');
        expect(page.get('.document-view').text()).toContain('沿江路线');
        await byLabel('返回文章').trigger('click');
        expect((await waitForEditor()).text()).toBe('');
        expect(send).not.toHaveBeenCalled();
    });

    it('appends a selected reply to the hidden draft without replacing its existing text', async () => {
        // ProseMirror scrolls to the inserted text. jsdom has no layout for DOM ranges.
        const createRange = document.createRange.bind(document);
        vi.spyOn(document, 'createRange').mockImplementation(() => Object.assign(createRange(), {
            getClientRects: () => [], getBoundingClientRect: () => new DOMRect()
        }));
        await openStudio('/creative/agent/41?articleId=99');
        const body = await waitForEditor();
        await byLabel('隐藏写作工作区').trigger('click');
        await store.sendMessage('帮我续写');
        await completeReply('## 第二节\n\n新的段落');
        expect(byLabel('写作工作区').isVisible()).toBe(false);

        await byLabel('追加到正文').trigger('click');
        expect(body.isVisible()).toBe(true);
        expect(body.findAll('h2, p').map(node => node.text())).toEqual(['第一节', '正文内容', '第二节', '新的段落']);
        expect(byLabel('文章标题').element.value).toBe('已有文章');
    });

    it('switches the editor into read-only preview and back without losing changes', async () => {
        await openStudio('/creative/agent?articleId=42');
        const body = await waitForEditor();
        page.getComponent(RichTextEditor).props('editor').commands.insertContent('尚未保存');
        await byLabel('预览文章').trigger('click');
        expect(body.attributes('contenteditable')).toBe('false');
        expect(body.text()).toContain('尚未保存');

        await byLabel('继续编辑').trigger('click');
        expect(body.attributes('contenteditable')).toBe('true');
        expect(body.text()).toContain('尚未保存');
    });

    it('keeps a blank canvas and unsaved edits in place through hide, full view and plan switches', async () => {
        await openStudio('/creative/agent/11');
        await byLabel('展开写作工作区').trigger('click');
        const body = await waitForEditor();
        expect(byLabel('文章标题').element.value).toBe('');
        expect(body.text()).toBe('');
        await byLabel('文章标题').setValue('我的文章');
        page.getComponent(RichTextEditor).props('editor').commands.insertContent('写到这里');
        await byLabel('进入完整视图').trigger('click');
        expect(page.get('.app-layout').classes()).toContain('full-workspace');
        await byLabel('退出完整视图').trigger('click');
        expect(page.get('.app-layout').classes()).not.toContain('full-workspace');
        await byLabel('隐藏写作工作区').trigger('click');
        expect(byLabel('写作工作区').isVisible()).toBe(false);
        await byLabel('展开写作工作区').trigger('click');
        expect(byLabel('文章标题').element.value).toBe('我的文章');

        request.post.mockResolvedValueOnce({ modelResult: { markdown: '## 计划内容', version: 2 } });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'plan', tool: 'read_writing_plan' }, true);
        expect(page.get('.document-view').text()).toContain('计划内容');
        expect(body.isVisible()).toBe(false);
        expect(byLabel('正文格式').isVisible()).toBe(false);
        await byLabel('返回文章').trigger('click');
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
        const bar = page.get('.workspace-bar');
        expect(bar.get('.tiptap-toolbar').isVisible()).toBe(true);
        expect(bar.text()).not.toContain('正文');
        const toggle = page.get('.canvas-titlebar > button:last-child');
        expect(toggle.attributes('aria-label')).toBe('隐藏大纲');
        await toggle.trigger('click');
        expect(byLabel('文章大纲').isVisible()).toBe(false);
        expect(byLabel('写作工作区').isVisible()).toBe(true);
        await byLabel('显示大纲').trigger('click');
        expect(byLabel('文章大纲').isVisible()).toBe(true);
        expect(store.sessionId).toBeNull();
        expect(send).not.toHaveBeenCalled();

        await byLabel('文章标题').setValue('暂未保存的标题');
        request.post.mockResolvedValueOnce({ sessionId: 17, articleId: 42 });
        await store.sendMessage('你好');
        expect(request.post).toHaveBeenCalledWith('/agent/session/create', { title: '你好', articleId: 42 });
        expect(store.sessionHistory).toEqual([]);
        expect(store.workspaceThreads[42].list[0].id).toBe(17);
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
        expect(byLabel('写作工作区').isVisible()).toBe(true);
        expect(page.get('.document-view').text()).toContain('正在写作');

        events.get('artifact.completed')({ ...run, finalArtifact: { articleId: 42, draftId: 91, versionNo: 3 } });
        const body = await waitForEditor();
        expect(store.workspaceArticleId).toBe(42);
        expect(store.workspaceThreads[42].list[0].id).toBe(11);
        expect(store.sessionHistory).toEqual([]);
        expect(body.attributes('contenteditable')).toBe('true');
        expect(body.text()).toContain('正文内容');
        expect(router.currentRoute.value.fullPath).toBe('/creative/agent/11');

        await router.push('/creative/agent/12');
        await flushPromises();
        expect(byLabel('写作工作区').isVisible()).toBe(false);
        await byLabel('展开写作工作区').trigger('click');
        expect((await waitForEditor()).text()).toBe('');
        expect(byLabel('文章标题').element.value).toBe('');
    });
});
