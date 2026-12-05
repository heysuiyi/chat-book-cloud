// @vitest-environment jsdom

import { createPinia } from 'pinia';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import router from '@/router/index.js';
import request from '@/utils/http.js';
import { useAgentStudioStore } from './agentStudio.js';

const send = vi.hoisted(() => vi.fn());
const socketEvents = vi.hoisted(() => new Map());
vi.mock('@/router/index.js', () => ({ default: { push: vi.fn(), replace: vi.fn() } }));
vi.mock('@/utils/http.js', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn(), warning: vi.fn() } }));
vi.mock('@/utils/websocket.js', () => ({
    formatWsUrl: () => 'ws://localhost',
    default: class {
        on(event, callback) { socketEvents.set(event, callback); }
        onOpen() {}
        onClose() {}
        onError() {}
        connect() {}
        isConnected() { return true; }
        send(...args) { return send(...args); }
    }
}));

describe('Agent Studio conversation state', () => {
    let store;

    beforeEach(() => {
        vi.resetAllMocks();
        socketEvents.clear();
        request.get.mockImplementation((_url, { params: { sessionId } }) => Promise.resolve({
            session: { id: sessionId, title: `会话 ${sessionId}` }
        }));
        store = useAgentStudioStore(createPinia());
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

    it('can stop queued first-draft generation from the same request', async () => {
        await store.hydrateSession(11);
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
        expect(await store.decideWorkspaceTool(proposal, true)).toBe(false);
        expect(request.post).toHaveBeenCalledTimes(1);
        expect(send).not.toHaveBeenCalled();
        expect(router.push).not.toHaveBeenCalled();
        expect(store.sessionId).toBe(13);
        expect(store.sessionHeading).toBe('会话 13');
        expect(store.messageDraft).toBe('当前会话的输入');
    });
});
