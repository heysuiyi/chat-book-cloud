// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import SocketService, { formatWsUrl } from './websocket.js';

vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn() } }));

class TestSocket {
    static CONNECTING = 0;
    static OPEN = 1;
    static CLOSING = 2;
    static CLOSED = 3;
    static all = [];

    constructor(url, protocols) {
        this.url = url;
        this.protocols = protocols;
        this.readyState = TestSocket.CONNECTING;
        this.sent = [];
        TestSocket.all.push(this);
    }
    open() {
        this.readyState = TestSocket.OPEN;
        this.onopen({});
    }
    receive(data) { this.onmessage({ data }); }
    send(data) { this.sent.push(JSON.parse(data)); }
    close() {
        this.readyState = TestSocket.CLOSED;
        this.onclose?.({});
    }
}

describe('SocketService', () => {
    let service;
    let token;
    beforeEach(() => {
        vi.useFakeTimers();
        vi.stubGlobal('WebSocket', TestSocket);
        TestSocket.all = [];
        token = 'first-token';
        service = new SocketService('ws://example.test/ws', () => token, {
            heartbeatInterval: 1000, heartbeatTimeout: 300, reconnectInterval: 100, connectTimeout: 1500
        });
    });
    afterEach(() => {
        service.close();
        vi.useRealTimers();
        vi.unstubAllGlobals();
    });

    it('handles absolute, root and relative API addresses', () => {
        expect(formatWsUrl('https://example.test/root/')).toBe('wss://example.test/root');
        expect(formatWsUrl('/')).toBe('ws://' + location.host);
        expect(formatWsUrl('/backend/')).toBe('ws://' + location.host + '/backend');
    });

    it('shares the handshake, checks liveness and reconnects with a fresh token', async () => {
        const opened = vi.fn(), closed = vi.fn(), received = vi.fn();
        service.onOpen(opened);
        service.onClose(closed);
        service.on('test', received);
        const waiting = Promise.all([service.whenOpen(), service.whenOpen()]);
        expect(TestSocket.all).toHaveLength(1);
        const [first] = TestSocket.all;
        first.open();
        await waiting;
        vi.advanceTimersByTime(1000);
        expect(first.sent).toEqual([{ type: 'PING' }]);
        first.receive('PONG');
        vi.advanceTimersByTime(1000);
        expect(first.sent).toHaveLength(2);
        token = 'renewed';
        vi.advanceTimersByTime(300);
        expect(closed).toHaveBeenCalledTimes(1);
        expect(service.isConnected()).toBe(false);
        expect(service.send('message.create', { content: 'do not retry' })).toBe(false);
        vi.advanceTimersByTime(100);
        expect(TestSocket.all).toHaveLength(2);
        const second = TestSocket.all[1];
        expect(second.protocols).toEqual(['renewed']);
        second.open();
        first.onclose({});
        first.onerror({});
        first.receive('{"type":"test","data":"stale"}');
        expect(received).not.toHaveBeenCalled();
        expect(second.sent).toEqual([]);
        expect(service.isConnected()).toBe(true);
        second.receive('{"type":"test","data":"fresh"}');
        expect(received).toHaveBeenCalledExactlyOnceWith('fresh');
        expect(opened).toHaveBeenCalledTimes(2);
        expect(closed).toHaveBeenCalledTimes(1);
    });

    it('fails a pending ACK immediately on disconnect and never replays a write', async () => {
        service.connect();
        const [first] = TestSocket.all;
        first.open();
        const pending = service.sendWithAck('CHAT', { content: 'hello' });
        first.close();
        await expect(pending).rejects.toThrow('disconnected');
        const reconnect = service.whenOpen();
        const second = TestSocket.all.at(-1);
        second.open();
        await reconnect;
        vi.advanceTimersByTime(250);
        expect(TestSocket.all).toHaveLength(2);
        expect(second.sent).toEqual([]);
        const confirmed = service.sendWithAck('CHAT', { content: 'new' });
        second.receive(JSON.stringify({ type: 'CHAT_ACK', requestId: second.sent[0].requestId, data: { code: 200 } }));
        await expect(confirmed).resolves.toEqual({ code: 200 });
        expect(service.pendingRequests.size).toBe(0);
    });

    it('bounds hanging handshakes, cleans up waiters and ignores late events after manual close', async () => {
        const firstWait = service.whenOpen(500);
        vi.advanceTimersByTime(500);
        await expect(firstWait).rejects.toThrow('timeout');
        vi.advanceTimersByTime(1100);
        expect(TestSocket.all).toHaveLength(2);
        const secondWait = service.whenOpen();
        service.close();
        await expect(secondWait).rejects.toThrow('disconnected');
        TestSocket.all.at(-1).open();
        window.dispatchEvent(new Event('online'));
        vi.advanceTimersByTime(30000);
        expect(service.isConnected()).toBe(false);
        expect(TestSocket.all).toHaveLength(2);
        expect(vi.getTimerCount()).toBe(0);
    });

    it('checks a half-open connection on network recovery without overlapping heartbeats', () => {
        service.connect();
        const [first] = TestSocket.all;
        first.open();
        window.dispatchEvent(new Event('online'));
        window.dispatchEvent(new Event('online'));
        expect(first.sent).toEqual([{ type: 'PING' }]);
        first.receive('{"type":"message.delta","data":{"delta":"hello"}}');
        vi.advanceTimersByTime(301);
        expect(service.isConnected()).toBe(true);
        window.dispatchEvent(new Event('online'));
        vi.advanceTimersByTime(301);
        expect(service.isConnected()).toBe(false);
        expect(first.sent).toHaveLength(2);
    });

    it('retries on network recovery after exhausting automatic attempts', async () => {
        service.options.maxReconnectAttempts = 1;
        service.connect();
        TestSocket.all[0].onerror({});
        vi.advanceTimersByTime(100);
        TestSocket.all[1].close();
        vi.advanceTimersByTime(5000);
        expect(TestSocket.all).toHaveLength(2);
        window.dispatchEvent(new Event('online'));
        TestSocket.all[2].open();
        expect(service.isConnected()).toBe(true);
    });
});
