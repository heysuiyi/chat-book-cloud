// @vitest-environment jsdom

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { RouterView } from 'vue-router';
import router from '@/router/index.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import request from '@/utils/http.js';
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

describe('Agent Studio writing workspace', () => {
    let page;
    let store;
    const byLabel = label => page.get(`[aria-label="${label}"]`);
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
        vi.resetAllMocks();
        events.clear();
        send.mockReturnValue(true);
        vi.stubGlobal('scrollTo', vi.fn());
        vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener() {}, removeEventListener() {} }));
        localStorage.setItem('token', 'test');
        request.get.mockImplementation(async (url, { params } = {}) => {
            if (url === '/user/bySelf') return { id: 7, userId: 7 };
            if (url === '/agent/session/detail') return { session: { id: params.sessionId, title: '测试会话' } };
            if (url === '/agent/session/page') return { list: [], total: 0 };
            if (url === '/agent/models/providers') return { providers: [] };
            if (url === '/article/query') return {
                id: params.id, status: 0, title: '已有文章', contentFormat: 'MARKDOWN', content: '## 第一节\n\n正文内容', currentVersionNo: 3
            };
            return [];
        });
    });

    afterEach(() => {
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
        await openStudio('/creative/agent/11?articleId=42');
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
        request.post.mockResolvedValueOnce({ sessionId: 17 });
        await store.sendMessage('你好');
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
