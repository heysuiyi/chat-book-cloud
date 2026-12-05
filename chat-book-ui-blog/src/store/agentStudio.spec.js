// @vitest-environment jsdom

import { createPinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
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
        onClose(callback) { socketEvents.set('close', callback); }
        onError() {}
        connect() {}
        isConnected() { return true; }
        send(...args) { return send(...args); }
        close() {}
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

    afterEach(() => {
        store.disconnectWebSocket();
        vi.useRealTimers();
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
        expect(store.chatting).toBe(true);
        await store.hydrateSession(11);
        expect(store.generatingDraft).toBe(false);
        expect(store.draft.draftId).toBe(91);
        expect(store.visibleMessages.at(-1).content).toBe('A 的首稿已完成');
    });

    it('clears interrupted runs for both the visible and background sessions when the socket closes', async () => {
        send.mockReturnValue(true);
        await store.hydrateSession(11);
        await store.sendMessage('问题 A');
        await store.hydrateSession(12);
        await store.sendMessage('问题 B');

        socketEvents.get('close')();

        expect(store.isSessionRunning(11)).toBe(false);
        expect(store.isSessionRunning(12)).toBe(false);
        await store.hydrateSession(11);
        expect(store.chatting).toBe(false);
        expect(store.chatStreamingStatusText).toContain('连接已断开');
        expect(store.visibleMessages.at(-1).content).toBe('问题 A');
    });
});
