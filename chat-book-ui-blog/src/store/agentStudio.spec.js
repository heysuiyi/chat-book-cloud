// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createMemoryHistory, createRouter, RouterView } from 'vue-router';
import router from '@/router/index.js';
import request from '@/utils/http.js';
import { notify } from '@/utils/feedback.js';
import AgentStudio from '@/views/creator/AgentStudio.vue';
import { useAgentStudioStore } from './agentStudio.js';

const send = vi.hoisted(() => vi.fn());
const socketEvents = vi.hoisted(() => new Map());
vi.mock('@/router/index.js', () => ({ default: { push: vi.fn(), replace: vi.fn() } }));
vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn(), warning: vi.fn() } }));
vi.mock('@/utils/websocket.js', () => ({
    formatWsUrl: () => 'ws://localhost',
    default: class {
        on(event, callback) { socketEvents.set(event, callback); }
        onOpen(callback) { socketEvents.set('open', callback); }
        onClose(callback) { socketEvents.set('close', callback); }
        onError() {}
        connect() {}
        isConnected() { return true; }
        send(...args) { return send(...args); }
        close() {}
    }
}));

describe('Agent Studio conversation state', () => {
    let pinia;
    let store;

    beforeEach(() => {
        vi.resetAllMocks();
        socketEvents.clear();
        request.get.mockImplementation((_url, { params: { sessionId } }) => Promise.resolve({
            session: { id: sessionId, title: `会话 ${sessionId}` }
        }));
        pinia = createPinia();
        store = useAgentStudioStore(pinia);
    });

    afterEach(() => {
        store.disconnectWebSocket();
        vi.useRealTimers();
    });

    it('loads the account selection, keeps it across chats and uses the server receipt to open the generated draft', async () => {
        send.mockReturnValue(true);
        request.get.mockResolvedValueOnce({ approvalMode: 'full-access' });
        await store.loadPermissions();
        await store.hydrateSession(11);
        await store.hydrateSession(12);
        expect(store.approvalMode).toBe('full-access');
        await store.sendMessage('请按计划生成首稿');
        const sent = send.mock.lastCall[1];
        expect(sent).toMatchObject({ approvalMode: 'full-access', sessionId: 12 });
        request.get.mockResolvedValueOnce({ articleId: 42, tools: [] });
        socketEvents.get('message.completed')({ sessionId: 12, requestId: sent.requestId,
            finalMessage: { id: 13, role: 'ASSISTANT', messageType: 'text', content: '首稿已保存为 v1。',
                payload: { operation: { tool: 'start_article_draft', articleId: 42 } } } });
        await flushPromises();
        expect(store.workspace.article.articleId).toBe(42);
        expect(store.session.articleId).toBe(42);
        expect(store.visibleMessages.at(-1).content).toBe('首稿已保存为 v1。');
        expect(store.editableTail).toBeFalsy();
        expect(send).toHaveBeenCalledTimes(1);
        expect(request.post).not.toHaveBeenCalled();
        request.put.mockResolvedValueOnce({ approvalMode: 'manual' });
        await store.selectPermission('manual');
        expect(request.put).toHaveBeenCalledWith('/agent/writing-permissions', { approvalMode: 'manual' });
        await store.sendMessage('请审稿', null, 'review_draft');
        expect(send.mock.lastCall[1]).toMatchObject({ requestedTool: 'review_draft', approvalMode: 'manual' });
    });

    it('will not submit an uncertain account permission or replace it with a local grant', async () => {
        await store.hydrateSession(11);
        request.put.mockRejectedValueOnce(new Error('offline'));
        await store.selectPermission('full-access');
        expect(store.approvalMode).toBe('manual');
        expect(store.permissionsError).toBe(true);
        request.get.mockResolvedValueOnce({ approvalMode: 'manual' });
        expect(await store.sendMessage('删除草稿')).toBe(false);
        expect(send).not.toHaveBeenCalled();
        await flushPromises();
        expect(store.permissionsError).toBe(false);
    });

    it('discards an in-flight permission response on account change and loads the new selection', async () => {
        let finishOld;
        request.get.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve; }));
        const old = store.loadPermissions();
        localStorage.setItem('token', 'another-account');
        try {
            request.get.mockResolvedValueOnce({ approvalMode: 'manual' });
            await store.loadPermissions();
            finishOld({ approvalMode: 'full-access' });
            await old;
            expect(store.approvalMode).toBe('manual');
            expect(store.permissionsBusy).toBe(false);
            expect(request.get).toHaveBeenCalledTimes(2);
        } finally {
            localStorage.removeItem('token');
        }
    });

    it('retains the message and attachments if the project text exceeds the server limit', async () => {
        await store.hydrateSession(11);
        store.messageDraft = '根据资料改稿';
        store.setProjectFiles([{ name: 'notes.md', text: async () => 'a'.repeat(1_000_001) }]);
        await store.submitMessageDraft();
        expect(notify.error).toHaveBeenCalledWith('项目资料总长度不能超过 100 万字符');
        expect(store.messageDraft).toBe('根据资料改稿');
        expect(store.projectFiles).toHaveLength(1);
        expect(request.post).not.toHaveBeenCalled();
        expect(send).not.toHaveBeenCalled();
    });

    it('uploads only the files of this message and sends a single-use reference instead of file contents', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        store.messageDraft = '根据资料改稿';
        store.setProjectFiles([{ name: 'notes.md', text: async () => '私有资料' }]);
        request.post.mockResolvedValueOnce({ projectInputId: 'one-use' });
        await store.submitMessageDraft();
        expect(request.post).toHaveBeenCalledWith('/agent/project-inputs', {
            sessionId: 11, files: [{ path: 'notes.md', text: '私有资料' }]
        });
        const sent = send.mock.lastCall[1];
        expect(sent).toMatchObject({ projectInputId: 'one-use', content: '根据资料改稿', approvalMode: 'manual' });
        expect(JSON.stringify(sent)).not.toContain('私有资料');
        expect(store.projectFiles).toEqual([]);
        socketEvents.get('message.completed')({ sessionId: 11, requestId: sent.requestId,
            finalMessage: { id: 12, role: 'ASSISTANT', messageType: 'text', content: '好了' } });
        await store.sendMessage('接着说');
        expect(send.mock.lastCall[1]).not.toHaveProperty('projectInputId');
        expect(request.post).toHaveBeenCalledTimes(1);
    });

    it('keeps unsaved canvas edits when the tool completed on its saved version', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11, articleId: 42 }, messages: [] });
        await store.hydrateSession(11);
        store.openWorkspaceArticle(42);
        store.workspace.article.dirty = true;
        const before = store.workspace.article;
        send.mockReturnValue(true);
        await store.sendMessage('修改第一句');
        socketEvents.get('message.completed')({ sessionId: 11, requestId: send.mock.lastCall[1].requestId,
            finalMessage: { id: 22, role: 'ASSISTANT', messageType: 'text', content: '保存为 v3。',
                payload: { operation: { tool: 'precise_edit_draft', articleId: 42 } } } });
        expect(store.workspace.article).toBe(before);
        expect(store.workspace.pending.articleId).toBe(42);
    });

    it('reuses answered forms during streaming and rechecks them when their response changes', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        store.messages.push(
            { id: 1, role: 'assistant', messageType: 'interactive_form', payload: { formId: 'form' } },
            { id: 2, role: 'user', messageType: 'text', payload: { interactionResponse: { formId: 'form' } } }
        );
        await store.sendMessage('继续');
        const form = store.visibleMessages[0];
        expect(form.interactionResponse.formId).toBe('form');
        expect(store.visibleMessages).toHaveLength(3);
        const requestId = send.mock.lastCall[1].requestId;
        socketEvents.get('message.delta')({ sessionId: 11, requestId, delta: '回答' });
        expect(store.visibleMessages.at(-1).content).toBe('回答');
        expect(store.visibleMessages[0]).toBe(form);
        store.messages[1].payload.interactionResponse = null;
        expect(store.visibleMessages[0].interactionResponse).toBeNull();
        expect(store.visibleMessages).toHaveLength(4);
    });

    it('branches from an assistant answer without sending a model request', async () => {
        await store.hydrateSession(11);
        request.get.mockResolvedValue({ list: [] });
        store.messageDraft = '留在源会话的输入';
        request.post.mockResolvedValueOnce({ sessionId: 42 });

        expect(await store.branchFromAnswer({ serverId: 18, role: 'assistant', messageType: 'text' })).toBe(true);

        expect(request.post).toHaveBeenCalledExactlyOnceWith('/agent/session/branch',
            expect.objectContaining({ sessionId: 11, anchorMessageId: 18, requestId: expect.any(String) }));
        expect(router.push).toHaveBeenCalledWith({ name: 'AgentStudio', params: { sessionId: 42 }, query: { focus: 'composer' } });
        expect(send).not.toHaveBeenCalled();
        expect(store.messageDraft).toBe('留在源会话的输入');
        request.get.mockResolvedValueOnce({ session: { id: 42 }, branchSource: { sessionId: 11, messageId: 18 } });
        await store.hydrateSession(42);
        expect(store.messageDraft).toBe('');
        expect(store.branchSource).toEqual({ sessionId: 11, messageId: 18 });
    });

    it('edits only the final completed plain turn in the original session', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [
            { id: 10, role: 'USER', messageType: 'text', content: '旧问题' },
            { id: 12, role: 'ASSISTANT', messageType: 'text', content: '旧回答', payload: { directReply: true, replyToMessageId: 10 } }
        ] });
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        expect(store.editableTail).toEqual({ messageId: 10, replyId: 12, canRestore: false });

        expect(await store.editAndResend(10, '新问题')).toBe(true);
        expect(store.visibleMessages.map(message => message.content)).toEqual(['新问题', '']);
        const [, sent] = send.mock.calls[0];
        expect(sent).toMatchObject({ sessionId: 11, replaceMessageId: 10, expectedReplyId: 12, content: '新问题' });
        expect(router.push).not.toHaveBeenCalled();
        socketEvents.get('message.completed')({ sessionId: 11, requestId: sent.requestId,
            replacedMessageId: 10, replacedReplyId: 12,
            userMessage: { id: 15, role: 'USER', messageType: 'text', content: '新问题', payload: { edited: true } },
            finalMessage: { id: 16, role: 'ASSISTANT', messageType: 'text', content: '新回答', payload: { directReply: true } }
        });
        await flushPromises();
        expect(store.visibleMessages.map(message => message.content)).toEqual(['新问题', '新回答']);
        expect(store.editableTail).toEqual({ messageId: 15, replyId: 16, canRestore: true });
    });

    it('replaces the stopped question from the composer even with identical text, keeping the prefix', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11, articleId: 42 }, messages: [
            { id: 7, role: 'USER', messageType: 'text', content: '相同的问题' },
            { id: 8, role: 'ASSISTANT', messageType: 'text', content: '前一轮' }
        ] });
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('相同的问题');
        const first = send.mock.lastCall[1];
        await store.interruptChat();
        expect(store.messageDraft).toBe('');
        socketEvents.get('message.stopped')(first);
        expect(store.messageDraft).toBe('相同的问题');

        await store.submitMessageDraft();
        const retry = send.mock.lastCall[1];
        expect(retry).toMatchObject({ sessionId: 11, replaceRequestId: first.requestId, content: '相同的问题' });
        expect(retry.requestId).not.toBe(first.requestId);
        expect(store.messageDraft).toBe('');
        expect(store.visibleMessages.map(m => m.content)).toEqual(['相同的问题', '前一轮', '相同的问题', '']);
        socketEvents.get('message.stopped')(first);
        socketEvents.get('message.completed')({ sessionId: 11, requestId: retry.requestId,
            replacedRequestId: first.requestId, userMessage: { id: 12, role: 'USER', messageType: 'text', content: '相同的问题' },
            finalMessage: { id: 13, role: 'ASSISTANT', messageType: 'text', content: '新回答',
                payload: { directReply: true, replyToMessageId: 12 } }
        });
        expect(store.visibleMessages.map(m => m.content)).toEqual(['相同的问题', '前一轮', '相同的问题', '新回答']);
        expect(store.editableTail).toEqual({ messageId: 12, replyId: 13, canRestore: false });
    });

    it('replaces an unanswered question by its saved ID after reloading the session', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [
            { id: 10, role: 'USER', messageType: 'text', content: '未回答' }
        ] });
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        expect(await store.editAndResend(10, '修改后')).toBe(true);
        const retry = send.mock.lastCall[1];
        expect(retry).toMatchObject({ replaceMessageId: 10, expectedReplyId: null, content: '修改后' });
        expect(store.visibleMessages.map(m => m.content)).toEqual(['修改后', '']);
        socketEvents.get('message.completed')({ sessionId: 11, requestId: retry.requestId, replacedMessageId: 10,
            userMessage: { id: 13, role: 'USER', content: '修改后' },
            finalMessage: { id: 14, role: 'ASSISTANT', content: '新回答' }
        });
        expect(store.visibleMessages.map(m => m.serverId)).toEqual([13, 14]);
    });

    it.each(['message.stopped', 'message.failed', 'close'])('restores the original answer on %s during an edit', async event => {
        request.get.mockResolvedValueOnce({ session: { id: 11, articleId: 42 }, messages: [
            { id: 10, role: 'USER', messageType: 'text', content: '原问题' },
            { id: 12, role: 'ASSISTANT', messageType: 'text', content: '原回答', payload: { directReply: true, replyToMessageId: 10 } }
        ] });
        await store.hydrateSession(11);
        store.messageDraft = '另写的下一条';
        send.mockReturnValue(true);
        expect(await store.editAndResend(10, '新问题')).toBe(true);
        const retry = send.mock.lastCall[1];
        socketEvents.get('message.delta')({ ...retry, delta: '不完整的回答' });
        socketEvents.get(event)(retry);
        if (event === 'close') {
            socketEvents.get('open')();
            socketEvents.get('run.state')({ ...retry, kind: 'chat', active: false });
            await flushPromises();
        }
        expect(store.visibleMessages.map(m => m.content)).toEqual(['原问题', '原回答']);
        expect(store.messageDraft).toBe('另写的下一条');
        expect(store.editableTail.messageId).toBe(10);
    });

    it.each(['interrupt', 'close', 'message.stopped'])('keeps a saved replacement during playback on %s', async event => {
        vi.useFakeTimers();
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [
            { id: 10, role: 'USER', content: '原问题' }
        ] });
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.editAndResend(10, '新问题');
        const retry = send.mock.lastCall[1];
        const content = '已经保存但尚未显示完的长回答';
        socketEvents.get('message.delta')({ ...retry, delta: content });
        socketEvents.get('message.completed')({ ...retry, replacedMessageId: 10,
            userMessage: { id: 11, role: 'USER', content: '新问题' },
            finalMessage: { id: 12, role: 'ASSISTANT', content }
        });
        expect(store.chatting).toBe(true);
        if (event === 'interrupt') await store.interruptChat();
        else socketEvents.get(event)(retry);
        await vi.advanceTimersByTimeAsync(1000);
        expect(send).toHaveBeenCalledTimes(1);
        expect(store.visibleMessages.map(m => m.content)).toEqual(['新问题', content]);
        expect(store.messageDraft).toBe('');
    });

    it('edits a failed question inline, replacing its local partial preview and preserving another draft', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('最初的问题');
        const first = send.mock.lastCall[1];
        socketEvents.get('message.delta')({ ...first, delta: '部分' });
        socketEvents.get('message.failed')(first);
        store.messageDraft = '下一条';
        expect(await store.editAndResend(store.visibleMessages[0].id, '改过的问题')).toBe(true);
        expect(send.mock.lastCall[1]).toMatchObject({ replaceRequestId: first.requestId, content: '改过的问题' });
        expect(store.visibleMessages.map(m => m.content)).toEqual(['改过的问题', '']);
        expect(store.messageDraft).toBe('下一条');
    });

    it('checks the interrupted request after returning to the session with an edited draft', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('问题');
        const first = send.mock.lastCall[1];
        socketEvents.get('message.stopped')(first);
        store.messageDraft = '改后的问题';
        await store.hydrateSession(12);
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [
            { id: 10, role: 'USER', messageType: 'text', content: '问题' }
        ] });
        await store.hydrateSession(11);
        await store.submitMessageDraft();

        expect(send.mock.lastCall[1]).toMatchObject({ replaceRequestId: first.requestId, content: '改后的问题' });
        expect(store.visibleMessages.map(m => m.content)).toEqual(['改后的问题', '']);
    });

    it('allows a new question after clearing the auto-filled edit', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('问题');
        socketEvents.get('message.stopped')(send.mock.lastCall[1]);
        store.messageDraft = '';
        store.messageDraft = '另一条消息';
        await store.submitMessageDraft();
        expect(send.mock.lastCall[1]).not.toHaveProperty('replaceRequestId');
        expect(store.visibleMessages.map(m => m.content)).toEqual(['问题', '另一条消息', '']);
    });

    it('keeps unsent text with the conversation and starts a fresh composer empty', async () => {
        await store.hydrateSession(11);
        store.messageDraft = '会话一的输入';
        const loading = store.hydrateSession(12);
        expect(store.messageDraft).toBe('');
        await loading;
        store.messageDraft = '会话二的输入';

        await store.hydrateSession(11);
        expect(store.messageDraft).toBe('会话一的输入');
        store.resetStudioState();
        expect(store.messageDraft).toBe('');
        store.messageDraft = '尚未创建的会话';
        await store.openFreshSession();
        expect(store.messageDraft).toBe('');

        await store.hydrateSession(12);
        expect(store.messageDraft).toBe('会话二的输入');
    });

    it.each([true, false])('keeps the first draft with its new session when send returns %s', async (sent) => {
        request.post.mockResolvedValueOnce({ sessionId: 13 });
        send.mockReturnValueOnce(sent);
        store.messageDraft = '第一条消息';

        await store.submitMessageDraft();

        expect(store.sessionId).toBe(13);
        expect(store.messageDraft).toBe(sent ? '' : '第一条消息');
        expect(send).toHaveBeenCalledWith('message.create', expect.objectContaining({ sessionId: 13, content: '第一条消息' }));
        store.resetStudioState();
        expect(store.messageDraft).toBe('');
    });

    it('opens the conversation when submitting the first message with Enter from a new session', async () => {
        const studioRouter = createRouter({
            history: createMemoryHistory(),
            routes: [{ name: 'AgentStudio', path: '/creative/agent/:sessionId?', component: AgentStudio }]
        });
        await studioRouter.push({ name: 'AgentStudio' });
        router.replace.mockImplementation(location => studioRouter.replace(location));
        let resolveDetail;
        const detail = new Promise(resolve => { resolveDetail = resolve; });
        request.get.mockImplementation(async (url) => {
            if (url === '/agent/writing-permissions') return { approvalMode: 'manual' };
            return url === '/agent/session/detail' ? detail : { providers: [] };
        });
        request.post.mockResolvedValueOnce({ sessionId: 13 });
        send.mockReturnValueOnce(true);
        const wrapper = mount(RouterView, {
            global: { plugins: [pinia, studioRouter], stubs: { Teleport: true, SessionSidebar: true, ModelPicker: true } }
        });

        try {
            const input = wrapper.get('.message-composer textarea');
            await input.setValue('第一条消息');
            await input.trigger('keydown', { key: 'Enter' });
            await flushPromises();
            resolveDetail({ session: { id: 13, title: '第一条消息' }, messages: [] });
            await flushPromises();

            expect(studioRouter.currentRoute.value.path).toBe('/creative/agent/13');
            expect(send).toHaveBeenCalledExactlyOnceWith('message.create', expect.objectContaining({ sessionId: 13, content: '第一条消息' }));
            expect(wrapper.get('[aria-label="你的消息"] .msg-bubble').text()).toBe('第一条消息');
            expect(wrapper.get('[aria-label="你的消息"] time').text()).toMatch(/^\d{1,2}:\d{2}$/);
            expect(wrapper.find('.chat-welcome').exists()).toBe(false);
            expect(wrapper.get('.message-composer textarea').element.value).toBe('');
            expect(request.get).not.toHaveBeenCalledWith('/agent/session/detail', { params: { sessionId: 13 } });
        } finally {
            wrapper.unmount();
        }
    });

    it('keeps an unsent message in its original session when switching during submission', async () => {
        await store.hydrateSession(11);
        store.messageDraft = '等待发送';

        const submitting = store.submitMessageDraft();
        await store.hydrateSession(12);
        store.messageDraft = '当前对话';
        await submitting;

        expect(send).not.toHaveBeenCalled();
        expect(store.messageDraft).toBe('当前对话');
        await store.hydrateSession(11);
        expect(store.messageDraft).toBe('等待发送');
    });

    it('keeps queued chat cancellable and ignores results for an older request', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('排队测试');
        const [, created] = send.mock.lastCall;
        const request = { sessionId: 11, requestId: created.requestId };

        socketEvents.get('message.status')({ ...request, phase: 'QUEUED', providerId: 'openai' });
        expect(store.chatting).toBe(true);
        expect(store.chatStreamingStatusText).toContain('openai');
        socketEvents.get('message.failed')({ ...request, requestId: 'older', message: '旧请求失败' });
        expect(store.chatting).toBe(true);

        await store.interruptChat();
        expect(send).toHaveBeenLastCalledWith('message.stop', request);
        socketEvents.get('message.stopped')(request);
        expect(store.chatting).toBe(false);
    });

    it('keeps context usage with its chat and restores it from the saved assistant message', async () => {
        const contextUsage = { inputTokens: 84_000, windowTokens: 475_000, model: 'fixture-model' };
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('记录上下文');
        const { requestId } = send.mock.lastCall[1];
        await store.hydrateSession(12);

        socketEvents.get('message.completed')({
            sessionId: 11, requestId, contextUsage,
            finalMessage: { id: 101, role: 'ASSISTANT', content: '回复' }
        });
        expect(store.contextUsage).toBeNull();
        await store.hydrateSession(11);
        expect(store.contextUsage).toEqual(contextUsage);

        store.resetStudioState();
        request.get.mockResolvedValueOnce({
            session: { id: 11 },
            messages: [{ id: 101, role: 'ASSISTANT', payload: JSON.stringify({ contextUsage }) }]
        });
        await store.hydrateSession(11);
        expect(store.contextUsage).toEqual(contextUsage);
    });

    it('keeps the same activity when the live reply completes and its history is loaded', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('读一下当前稿件');
        const correlation = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        const summary = { id: 'summary:1', kind: 'reasoning', title: '思考摘要', status: 'running' };
        const reading = { id: 'read-draft', kind: 'tool', title: '读取当前稿件', status: 'running' };
        const finished = { ...reading, status: 'completed', detail: '重试机制' };
        const updatedSummary = { ...summary, detail: '先读取当前稿件。' };
        socketEvents.get('message.activity')({ ...correlation, change: { revision: 1, item: summary, delta: '先读取' } });
        socketEvents.get('message.activity')({ ...correlation, change: { revision: 2, item: summary, delta: '当前稿件。' } });
        socketEvents.get('message.activity')({ ...correlation, change: { revision: 3, item: reading } });
        socketEvents.get('message.activity')({ ...correlation, change: { revision: 4, item: finished } });
        socketEvents.get('message.activity')({ ...correlation, change: { revision: 3, item: reading } });
        expect(store.visibleMessages.at(-1).activity.items).toEqual([updatedSummary, finished]);

        const activity = { revision: 5, items: [{ ...updatedSummary, status: 'completed' }, finished], durationMs: 120 };
        const finalMessage = { id: 106, role: 'ASSISTANT', content: '读完了', payload: { activity } };
        socketEvents.get('message.completed')({ ...correlation, finalMessage });
        expect(store.visibleMessages.at(-1).activity).toEqual(activity);

        request.get.mockResolvedValueOnce({
            session: { id: 11 },
            messages: [{ ...finalMessage, payload: JSON.stringify(finalMessage.payload) }]
        });
        await store.hydrateSession(11);
        expect(store.visibleMessages.at(-1).activity).toEqual(activity);
    });

    it('retains a newer approval update when a slower history response arrives', async () => {
        const approval = { id: 'a1', kind: 'tool', title: '保存写作计划', approvalId: 'a1', status: 'awaiting_approval' };
        const waiting = { revision: 1, items: [approval] };
        const completed = { revision: 4, items: [{ ...approval, status: 'completed' }] };
        const original = { id: 107, role: 'ASSISTANT', messageType: 'tool_approval', payload: { activity: waiting } };
        await store.hydrateSession(11);
        store.connectWebSocket();
        let resolveHistory;
        request.get.mockReturnValueOnce(new Promise(resolve => { resolveHistory = resolve; }));
        const loading = store.hydrateSession(11);
        socketEvents.get('message.activity')({ sessionId: 11, messageId: 107, activity: completed });
        resolveHistory({ session: { id: 11 }, messages: [original] });
        await loading;
        expect(store.visibleMessages.at(-1).activity).toEqual(completed);
    });

    it('only sends a tool selection for an unedited, parameterless menu request', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        store.stageToolRequest('请帮我审稿。', 'review_draft');
        expect(send).not.toHaveBeenCalled();
        await store.submitMessageDraft();
        expect(send).toHaveBeenLastCalledWith('message.create', expect.objectContaining({
            sessionId: 11, content: '请帮我审稿。', requestedTool: 'review_draft'
        }));
        await store.hydrateSession(12);
        store.stageToolRequest('请帮我提交发布。', 'publish_article_draft');
        store.messageDraft = '请帮我提交发布。但先解释送审规则，不要操作。';
        await store.submitMessageDraft();
        expect(send.mock.lastCall[1].sessionId).toBe(12);
        expect(send.mock.lastCall[1]).not.toHaveProperty('requestedTool');
    });

    it('keeps a pending operation in its own conversation and resumes only from the server receipt', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        await store.sendMessage('改开头，再检查标题');
        const card = { sessionId: 11, approvalId: 'card-1', tool: 'save_writing_plan', title: '保存计划' };
        socketEvents.get('message.completed')({ sessionId: 11, requestId: send.mock.lastCall[1].requestId,
            finalMessage: { id: 12, role: 'ASSISTANT', messageType: 'tool_approval', payload: card } });
        expect(store.pendingApproval).toEqual({ approvalId: 'card-1', ready: false });
        expect(await store.sendMessage('另一个任务')).toBe(false);
        expect(await store.branchFromAnswer({ serverId: 10, role: 'assistant', messageType: 'text' })).toBe(false);
        request.post.mockResolvedValueOnce({ modelResult: { version: 1, markdown: '# 计划' } });
        await store.decideWorkspaceTool(card, true);
        expect(send.mock.lastCall[1]).toMatchObject({ sessionId: 11, toolResultApprovalId: 'card-1' });
        expect(send.mock.lastCall[1]).not.toHaveProperty('content');
        expect(store.pendingApproval.ready).toBe(true);
        socketEvents.get('message.completed')({ sessionId: 11, requestId: send.mock.lastCall[1].requestId,
            finalMessage: { id: 13, role: 'ASSISTANT', messageType: 'text', content: '已检查标题' } });
        expect(store.pendingApproval).toBeNull();
        expect(await store.sendMessage('另一个任务')).toBe(true);
    });

    it('restores approval after refresh and unlocks the composer on explicit cancellation', async () => {
        const pendingApproval = { approvalId: 'card-2', ready: false };
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [], pendingApproval });
        await store.hydrateSession(11);
        expect(store.pendingApproval).toEqual(pendingApproval);
        request.post.mockResolvedValueOnce(null);
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'card-2', tool: 'revise_draft' }, false);
        expect(store.pendingApproval).toBeNull();
        expect(send).not.toHaveBeenCalled();
    });

    it('can retry the reply from a settled receipt after refresh without confirming the operation twice', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [],
            pendingApproval: { approvalId: 'completed', ready: true } });
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        expect(await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'completed', tool: 'revise_draft' }, true)).toBe(false);
        expect(await store.sendMessage('', 'completed')).toBe(true);
        expect(send.mock.lastCall[1]).toMatchObject({ sessionId: 11, toolResultApprovalId: 'completed' });
        expect(request.post).not.toHaveBeenCalledWith('/agent/tools/decision', expect.anything(), expect.anything());
    });

    it('keeps unsent input when a plan is approved and does not prefill on viewing a plan', async () => {
        await store.hydrateSession(11);
        store.messageDraft = '我想先调整读者定位';
        send.mockReturnValue(true);
        request.post.mockResolvedValue({ modelResult: { version: 2, markdown: '# 新提纲' } });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'update', tool: 'update_writing_plan' }, true);
        expect(store.messageDraft).toBe('我想先调整读者定位');
        await store.hydrateSession(12);
        await store.decideWorkspaceTool({ sessionId: 12, approvalId: 'read', tool: 'read_writing_plan' }, true);
        expect(store.messageDraft).toBe('');
    });

    it('looks up the actual Auto draft model without letting a late catalog replace newer progress', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        const { sessionId, requestId, modelSelection } = send.mock.lastCall[1];
        expect(modelSelection.mode).toBe('AUTO');
        const status = socketEvents.get('artifact.status');
        const running = { sessionId, requestId, phase: 'RUNNING', modelId: 'writer' };
        const firstCatalog = Promise.withResolvers();
        request.get.mockReturnValueOnce(firstCatalog.promise);
        status({ ...running, providerId: 'deepseek' });
        expect(store.draftStreamingStatusText).toBe('正在调用模型…');

        request.get.mockResolvedValueOnce({ source: 'managed', models: [{ id: 'writer', label: '小砚（本地）' }] });
        status({ ...running, providerId: 'openai' });
        await flushPromises();
        expect(store.draftStreamingStatusText).toBe('正在调用 小砚（本地）…');
        status({ sessionId, requestId, statusText: '正在整理章节…' });
        firstCatalog.resolve({ source: 'managed', models: [{ id: 'writer', label: '其他模型' }] });
        await flushPromises();
        expect(store.draftStreamingStatusText).toBe('正在整理章节…');
    });

    it('can stop queued first-draft generation from the same request', async () => {
        await store.hydrateSession(11);
        store.openPlanDocument = { version: 1, markdown: '# 已保存的提纲' };
        send.mockReturnValue(true);
        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        const [type, created] = send.mock.lastCall;
        expect(type).toBe('artifact.generate');
        const requestId = { sessionId: 11, requestId: created.requestId };

        socketEvents.get('artifact.status')({ ...requestId, phase: 'QUEUED', statusText: '正在等待可用模型…' });
        expect(store.generatingDraft).toBe(true);
        expect(store.draftStreamingStatusText).toBe('正在等待可用模型…');
        await store.interruptDraft();
        expect(send).toHaveBeenLastCalledWith('artifact.stop', requestId);
        socketEvents.get('artifact.stopped')(requestId);
        expect(store.generatingDraft).toBe(false);
        expect(store.workspace.tab).toBe('outline');
        expect(store.messageDraft).toContain('生成首稿');

        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        expect(store.messageDraft).toBe('');
        socketEvents.get('artifact.completed')({
            sessionId: 11, requestId: send.mock.lastCall[1].requestId,
            finalArtifact: { articleId: 27, draftId: 92, versionNo: 1, title: '首稿', markdown: '正文' }
        });
        expect(store.messageDraft).toContain('检查首稿');
    });

    it('preserves text the author edited before retrying from the draft card', async () => {
        await store.hydrateSession(11);
        store.openPlanDocument = { version: 1, markdown: '# 计划' };
        send.mockReturnValue(true);
        const proposal = { sessionId: 11, approvalId: 'write', tool: 'start_article_draft' };
        request.post.mockResolvedValue({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool(proposal, true);
        socketEvents.get('artifact.stopped')({ sessionId: 11, requestId: send.mock.lastCall[1].requestId });
        store.messageDraft += '另外请帮我复核例子。';
        await store.decideWorkspaceTool(proposal, true);
        expect(store.messageDraft).toContain('复核例子');
    });

    it('keeps the workspace hidden on completion and offers the new article without discarding edits', async () => {
        await store.hydrateSession(11);
        store.openWritingWorkspace();
        const manual = store.workspace.article;
        manual.dirty = true;
        send.mockReturnValue(true);
        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        const run = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        store.workspace.visible = false;
        socketEvents.get('artifact.completed')({ ...run, finalArtifact: { articleId: 31, content: 'AI 草稿' } });
        await flushPromises();

        expect(store.workspace.visible).toBe(false);
        store.openWritingWorkspace();
        expect(store.workspace.article).toBe(manual);
        expect(store.workspace.pending).toMatchObject({ articleId: 31, seed: { content: 'AI 草稿' } });
        expect(store.messageDraft).toBe('');
        expect(router.push).not.toHaveBeenCalled();
    });

    it('retains the partial text for editing when a draft is stopped', async () => {
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        const run = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        socketEvents.get('artifact.delta')({ ...run, chunk: '{"title":"新稿","content":"第一段' });
        await store.interruptDraft();
        socketEvents.get('artifact.stopped')(run);
        expect(store.workspace.article).toMatchObject({ articleId: null, seed: { title: '新稿', content: '第一段' } });
        expect(store.generatingDraft).toBe(false);
        expect(store.draft).toBeNull();
    });

    it('opens an approved draft inline and refreshes only the target of a publication change', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11, articleId: 42 } });
        await store.hydrateSession(11);
        send.mockReturnValue(true);
        request.post.mockResolvedValueOnce({ editorDraft: { articleId: 42 } });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'open', tool: 'open_draft_editor' }, true);
        const initial = store.workspace.article;
        expect(initial.articleId).toBe(42);
        expect(store.workspace.visible).toBe(true);
        socketEvents.get('message.completed')({ sessionId: 11, requestId: send.mock.lastCall[1].requestId,
            finalMessage: { id: 12, role: 'ASSISTANT', messageType: 'text', content: '已打开文章' } });
        store.workspace.visible = false;
        const publish = articleId => store.decideWorkspaceTool({
            sessionId: 11, approvalId: 'publish', tool: 'publish_article_draft', article: { articleId }
        }, true);
        expect(await publish(17)).toBe(false);
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(store.workspace.article).toBe(initial);
        await publish(42);
        expect(store.workspace.article).not.toBe(initial);
        expect(store.workspace.article.articleId).toBe(42);
        expect(store.workspace.visible).toBe(false);
        expect(router.push).not.toHaveBeenCalled();
    });

    it('keeps the canvas untouched when project evidence is insufficient and continues with just the receipt', async () => {
        request.get.mockResolvedValueOnce({ session: { id: 11, articleId: 42 } });
        await store.hydrateSession(11);
        const article = store.workspace.article;
        store.workspace.visible = false;
        const proposal = { sessionId: 11, approvalId: 'sources', tool: 'revise_with_project_files', article: { articleId: 42 } };
        const reason = '所选资料不足以支持改稿，请补充相关原文。';
        request.post.mockResolvedValueOnce({ modelResult: { collection: { status: 'INSUFFICIENT' }, saved: false, reason } });
        send.mockReturnValue(true);

        await store.decideWorkspaceTool(proposal, true, [{ path: 'notes.md', text: '仅允许本次读取' }]);

        expect(notify.warning).toHaveBeenCalledWith(reason);
        expect(store.workspace.article).toBe(article);
        expect(store.workspace.visible).toBe(false);
        expect(send).toHaveBeenCalledExactlyOnceWith('message.create',
            expect.objectContaining({ sessionId: 11, toolResultApprovalId: 'sources' }));
        expect(send.mock.lastCall[1]).not.toHaveProperty('files');
    });

    it('ignores a late session response and a tool decision from the previous conversation', async () => {
        await store.hydrateSession(11);
        const proposal = { sessionId: 11, approvalId: 'open', tool: 'open_draft_editor' };
        const decision = Promise.withResolvers();
        request.post.mockReturnValueOnce(decision.promise);
        const approval = store.decideWorkspaceTool(proposal, true);

        const secondSession = Promise.withResolvers();
        request.get.mockReturnValueOnce(secondSession.promise);
        const earlierLoad = store.hydrateSession(12);
        await store.hydrateSession(13);
        store.messageDraft = '当前会话的输入';
        secondSession.resolve({ session: { id: 12, title: '旧会话' } });
        decision.resolve({ editorDraft: { articleId: 45 } });
        await earlierLoad;

        expect(await approval).toBe(false);
        expect(store.workspace.article).toBeNull();
        expect(await store.decideWorkspaceTool(proposal, true)).toBe(false);
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(send).not.toHaveBeenCalled();
        expect(router.push).not.toHaveBeenCalled();
        expect(store.sessionId).toBe(13);
        expect(store.sessionHeading).toBe('会话 13');
        expect(store.messageDraft).toBe('当前会话的输入');
    });

    it('does not bind an autosaved article when a background reply finishes', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('问题 A');
        const first = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        store.openWritingWorkspace();
        Object.assign(store.workspace.article, { articleId: 32, saved: { title: '文章 A', versionNo: 1 } });
        await flushPromises();
        expect(request.post).not.toHaveBeenCalled();
        await store.hydrateSession(12);
        socketEvents.get('message.completed')({
            ...first, finalMessage: { id: 101, role: 'ASSISTANT', content: '回答 A' }
        });
        await flushPromises();
        expect(request.post).not.toHaveBeenCalled();
        expect(store.articleOfSession(11)).toBeNull();
        expect(store.sessionId).toBe(12);
        expect(store.targetArticleId).toBeNull();
    });

    it('streams in two sessions and restores the original turn including deltas received in the background', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('问题 A');
        const first = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        socketEvents.get('message.status')({ ...first, phase: 'QUEUED', providerId: 'openai' });

        await store.openSessionHistory(12);
        expect(router.push).toHaveBeenLastCalledWith({ name: 'AgentStudio', params: { sessionId: 12 } });
        await store.hydrateSession(12);
        expect(store.chatting).toBe(false);
        await store.sendMessage('问题 B');
        const second = { sessionId: 12, requestId: send.mock.lastCall[1].requestId };

        socketEvents.get('message.delta')({ ...first, delta: '后台一段' });
        socketEvents.get('message.delta')({ ...second, delta: '前台内容' });
        socketEvents.get('message.delta')({ ...first, delta: '加上第二段' });
        socketEvents.get('message.delta')({ sessionId: 11, requestId: second.requestId, delta: '串入的内容' });
        expect(store.visibleMessages.at(-1).content).toContain('前台');

        await store.hydrateSession(11);
        expect(request.get).toHaveBeenCalledTimes(2);
        expect(store.chatting).toBe(true);
        expect(store.visibleMessages.at(-1).content).toContain('后台');
        socketEvents.get('message.completed')({
            ...first, finalMessage: { id: 101, role: 'ASSISTANT', content: '会话 A 的最终回复' }
        });
        await vi.advanceTimersByTimeAsync(1000);
        expect(store.chatting).toBe(false);
        expect(store.visibleMessages.at(-1).content).toBe('会话 A 的最终回复');

        await store.hydrateSession(12);
        expect(store.chatting).toBe(true);
        expect(store.visibleMessages.at(-1).content).toBe('前台内容');
    });

    it('stops the original request even when the selected session changes before sending the stop', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('问题 A');
        const first = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        await store.hydrateSession(12);
        await store.sendMessage('问题 B');
        const second = { sessionId: 12, requestId: send.mock.lastCall[1].requestId };

        const stopping = store.interruptChat();
        await store.hydrateSession(11);
        expect(await stopping).toBe(true);
        expect(send).toHaveBeenLastCalledWith('message.stop', second);
        socketEvents.get('message.stopped')(second);
        expect(store.chatting).toBe(true);
        socketEvents.get('message.delta')({ ...first, delta: 'A 仍在回复' });
        expect(store.visibleMessages.at(-1).content).toContain('A');
        await store.hydrateSession(12);
        expect(store.chatting).toBe(false);
        expect(store.interruptingChat).toBe(false);
    });

    it('keeps first-draft progress and the approval continuation in the original session', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        const approval = Promise.withResolvers();
        request.post.mockReturnValueOnce(approval.promise);
        const generating = store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        await store.openFreshSession();
        expect(router.push).toHaveBeenLastCalledWith({ name: 'AgentStudio' });
        await store.hydrateSession(12);
        approval.resolve({ sessionId: 11, approvalId: 'write' });
        expect(await generating).toBe(true);
        const firstDraft = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        await store.sendMessage('B 的问题');
        socketEvents.get('artifact.status')({ ...firstDraft, phase: 'QUEUED', providerId: 'openai' });
        expect(store.generatingDraft).toBe(false);
        await store.hydrateSession(11);
        expect(store.draftStreamingStatusText).toContain('openai');
        await store.hydrateSession(12);

        socketEvents.get('artifact.completed')({
            ...firstDraft, finalArtifact: { draftId: 91, versionNo: 1, title: 'A 的首稿', markdown: 'A 的正文' }
        });
        await vi.waitFor(() => expect(send).toHaveBeenLastCalledWith('message.create',
            expect.objectContaining({ sessionId: 11, toolResultApprovalId: 'write' })));
        const continuation = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        socketEvents.get('message.completed')({
            ...continuation, finalMessage: { id: 102, role: 'ASSISTANT', content: 'A 的首稿已完成' }
        });
        expect(store.draft).toBeNull();
        expect(store.workspace.visible).toBe(false);
        expect(store.chatting).toBe(true);
        await store.hydrateSession(11);
        expect(store.generatingDraft).toBe(false);
        expect(store.draft.draftId).toBe(91);
        expect(store.workspace.article.seed.content).toBe('A 的正文');
        expect(store.visibleMessages.at(-1).content).toBe('A 的首稿已完成');
    });

    it('reconnects both sessions by request id without resubmitting and restores a saved answer in the background', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('问题 A');
        const first = { sessionId: 11, requestId: send.mock.lastCall[1].requestId, kind: 'chat' };
        await store.hydrateSession(12);
        await store.sendMessage('问题 B');
        const second = { sessionId: 12, requestId: send.mock.lastCall[1].requestId, kind: 'chat' };
        socketEvents.get('message.delta')({ ...second, delta: '断线前' });
        socketEvents.get('close')();
        expect(store.chatConnectionNotice).toContain('正在重连');
        expect(store.visibleMessages.at(-1).content).toContain('断');
        socketEvents.get('open')();
        expect(send.mock.calls.slice(2)).toEqual([['run.resume', first], ['run.resume', second]]);
        socketEvents.get('run.state')({ ...second, active: true });
        request.get.mockResolvedValueOnce({ session: { id: 11 }, recoveredMessageId: 11, messages: [
            { id: 10, role: 'USER', content: '问题 A' }, { id: 11, role: 'ASSISTANT', content: '离线时已生成' }
        ] });
        socketEvents.get('run.state')({ ...first, active: false });
        await flushPromises();
        expect(request.get).toHaveBeenLastCalledWith('/agent/session/detail', {
            params: { sessionId: 11, requestId: first.requestId }
        });
        expect(store.isSessionRunning(11)).toBe(false);
        expect(store.isSessionRunning(12)).toBe(true);
        expect(store.chatConnectionNotice).toBe('');
        socketEvents.get('message.completed')({ ...second, resumed: true,
            telemetry: { previewFallbackApplied: true }, finalMessage: { id: 12, role: 'ASSISTANT', content: '完整的回答 B' } });
        await vi.waitFor(() => expect(store.chatting).toBe(false));
        expect(store.visibleMessages.at(-1).content).toBe('完整的回答 B');
        await store.hydrateSession(11);
        expect(store.visibleMessages.map(item => item.content)).toEqual(['问题 A', '离线时已生成']);
        expect(send).toHaveBeenCalledTimes(4);
    });

    it('keeps an answer saved offline when stop is clicked before the resume result arrives', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        socketEvents.get('close')();
        socketEvents.get('open')();
        const [, run] = send.mock.lastCall;
        const stopping = store.interruptChat();
        await flushPromises();
        expect(send).toHaveBeenLastCalledWith('run.resume', run);
        request.get.mockResolvedValueOnce({ session: { id: 11 }, recoveredMessageId: 23, messages: [
            { id: 22, role: 'USER', content: 'hi' },
            { id: 23, role: 'ASSISTANT', content: '离线期间已完成' }
        ] });
        socketEvents.get('run.state')({ ...run, active: false });
        expect(await stopping).toBe(false);
        await flushPromises();
        expect(store.visibleMessages.at(-1).content).toBe('离线期间已完成');
        expect(store.chatting).toBe(false);
        expect(store.interruptingChat).toBe(false);
        expect(send).toHaveBeenCalledTimes(2);
    });

    it('sends a pending stop exactly once after a resumed request is confirmed active', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        socketEvents.get('close')();
        socketEvents.get('open')();
        const [, run] = send.mock.lastCall;
        const stopping = store.interruptChat();
        await flushPromises();
        expect(send).toHaveBeenCalledTimes(2);
        expect(await store.interruptChat()).toBe(false);
        socketEvents.get('run.state')({ ...run, active: true });
        expect(await stopping).toBe(true);
        expect(store.interruptingChat).toBe(true);
        expect(send).toHaveBeenLastCalledWith('message.stop', { sessionId: 11, requestId: run.requestId });
        expect(send).toHaveBeenCalledTimes(3);
        socketEvents.get('message.stopped')(run);
        expect(store.messageDraft).toBe('hi');
        expect(notify.error).not.toHaveBeenCalled();
    });

    it('checks a missing start and reconciles a lost stop receipt with the saved reply', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        const run = { sessionId: 11, requestId: send.mock.lastCall[1].requestId, kind: 'chat' };
        socketEvents.get('message.completed')({ sessionId: 11 });
        await vi.advanceTimersByTimeAsync(12000);
        expect(send).toHaveBeenLastCalledWith('run.resume', run);
        socketEvents.get('run.state')({ ...run, active: true });
        await store.interruptChat();
        store.messageDraft = '下一句';
        await vi.advanceTimersByTimeAsync(7000);
        socketEvents.get('message.status')({ ...run, phase: 'QUEUED' });
        await vi.advanceTimersByTimeAsync(1000);
        expect(send).toHaveBeenLastCalledWith('run.resume', run);
        request.get.mockResolvedValueOnce({ session: { id: 11 }, recoveredMessageId: 23, messages: [
            { id: 22, role: 'USER', content: 'hi' },
            { id: 23, role: 'ASSISTANT', content: '已经保存的回答' }
        ] });
        socketEvents.get('run.state')({ ...run, active: false });
        await vi.advanceTimersByTimeAsync(0);
        expect(store.visibleMessages.at(-1).content).toBe('已经保存的回答');
        expect(store.messageDraft).toBe('下一句');
        expect(store.chatting).toBe(false);
        expect(store.interruptingChat).toBe(false);
        expect(vi.getTimerCount()).toBe(0);
    });

    it('allows stopping again after a lost stop request and a positive status check', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        const run = { sessionId: 11, requestId: send.mock.lastCall[1].requestId };
        await store.interruptChat();
        await vi.advanceTimersByTimeAsync(8000);
        socketEvents.get('run.state')({ ...run, kind: 'chat', active: true });
        expect(store.interruptingChat).toBe(false);
        expect(store.chatting).toBe(true);
        await store.interruptChat();
        expect(send).toHaveBeenLastCalledWith('message.stop', run);
        socketEvents.get('message.stopped')(run);
        expect(store.messageDraft).toBe('hi');
        expect(vi.getTimerCount()).toBe(0);
    });

    it('bounds a silent socket and a stalled history request, ignoring late results after a new send', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('旧问题');
        const old = send.mock.lastCall[1];
        const pending = Promise.withResolvers();
        request.get.mockReturnValueOnce(pending.promise);
        await vi.advanceTimersByTimeAsync(30000);
        expect(store.chatting).toBe(false);
        expect(store.messageDraft).toBe('旧问题');
        expect(notify.error).toHaveBeenCalledWith(expect.stringContaining('未能确认'));
        await store.sendMessage('新问题');
        pending.resolve({ session: { id: 11 }, messages: [{ id: 99, role: 'ASSISTANT', content: '旧回复' }] });
        socketEvents.get('message.completed')(old);
        await vi.advanceTimersByTimeAsync(0);
        expect(store.chatting).toBe(true);
        expect(store.visibleMessages.at(-2).content).toBe('新问题');
        store.disconnectWebSocket();
        expect(vi.getTimerCount()).toBe(0);
    });

    it('prefers a terminal event to a pending history sync even when a stop was in flight', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        const run = send.mock.lastCall[1];
        await store.interruptChat();
        const pending = Promise.withResolvers();
        request.get.mockReturnValueOnce(pending.promise);
        await vi.advanceTimersByTimeAsync(16000);
        socketEvents.get('message.completed')({ ...run, finalMessage: { id: 31, role: 'ASSISTANT', content: '完成' } });
        pending.resolve({ session: { id: 11 }, messages: [] });
        await vi.advanceTimersByTimeAsync(12000);
        expect(store.chatting).toBe(false);
        expect(store.interruptingChat).toBe(false);
        expect(store.visibleMessages.at(-1).content).toBe('完成');
        expect(notify.error).not.toHaveBeenCalled();
    });

    it('bounds a confirmed but silent run and keeps its saved question editable without duplicating it', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        const run = send.mock.lastCall[1];
        socketEvents.get('message.started')(run);
        request.get.mockResolvedValueOnce({ session: { id: 11 }, recoveredMessageId: 41,
            messages: [{ id: 41, role: 'USER', content: 'hi' }] });
        for (let i = 0; i < 7; i++) {
            await vi.advanceTimersByTimeAsync(45000);
            expect(send).toHaveBeenLastCalledWith('run.resume',
                { kind: 'chat', sessionId: 11, requestId: run.requestId });
            socketEvents.get('run.state')({ ...run, kind: 'chat', active: true });
        }
        await vi.advanceTimersByTimeAsync(15000);
        expect(store.chatting).toBe(false);
        expect(store.messageDraft).toBe('hi');
        await store.submitMessageDraft();
        expect(send.mock.lastCall[1].replaceMessageId).toBe(41);
        expect(store.visibleMessages.map(item => item.content)).toEqual(['hi', '']);
    });

    it('does not treat another tab’s newer exchange as the missing reply or prolong a failed handshake', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('hi');
        store.messageDraft = '下一句';
        socketEvents.get('close')();
        request.get.mockResolvedValueOnce({ session: { id: 11 }, messages: [
            { id: 22, role: 'USER', content: 'hi' },
            { id: 23, role: 'ASSISTANT', content: '另一个页面的回答' }
        ] });
        await vi.advanceTimersByTimeAsync(15000);
        socketEvents.get('close')();
        await vi.advanceTimersByTimeAsync(5000);
        expect(store.chatting).toBe(false);
        expect(store.visibleMessages.at(-1).content).toBe('hi');
        expect(store.messageDraft).toBe('下一句');
        expect(send).toHaveBeenCalledTimes(1);
    });

    it('keeps an unsaved canvas when the finished draft is recovered after disconnect', async () => {
        vi.useFakeTimers();
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        store.openWritingWorkspace();
        const original = store.workspace.article;
        original.dirty = true;
        request.post.mockResolvedValueOnce({ sessionId: 11, approvalId: 'write' });
        await store.decideWorkspaceTool({ sessionId: 11, approvalId: 'write', tool: 'start_article_draft' }, true);
        const run = { sessionId: 11, requestId: send.mock.lastCall[1].requestId, kind: 'draft' };
        socketEvents.get('close')();
        socketEvents.get('open')();
        expect(send).toHaveBeenLastCalledWith('run.resume', run);
        request.get.mockResolvedValueOnce({ session: { id: 11, articleId: 50 },
            draft: { draftId: 20, articleId: 50, content: '首稿' } });
        socketEvents.get('run.state')({ ...run, active: false });
        await vi.advanceTimersByTimeAsync(0);
        expect(store.generatingDraft).toBe(false);
        expect(store.workspace.article).toBe(original);
        expect(store.workspace.pending.seed.content).toBe('首稿');
        expect(send).toHaveBeenCalledTimes(2);
        expect(request.post).toHaveBeenCalledTimes(1);
    });
});
