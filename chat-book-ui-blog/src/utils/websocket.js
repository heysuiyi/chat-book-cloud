import { notify } from '@/utils/feedback.js';

export function formatWsUrl(baseUrl) {
    if (!baseUrl) return '';
    const url = new URL(baseUrl, window.location.href);
    if (url.protocol === 'https:') url.protocol = 'wss:';
    if (url.protocol === 'http:') url.protocol = 'ws:';
    return url.href.replace(/\/$/, '');
}

export default class SocketService {
    constructor(url, token, options = {}) {
        this.url = url;
        this.token = token;
        this.options = {
            connectTimeout: 8000,
            reconnectInterval: 1000,
            maxReconnectInterval: 15000,
            maxReconnectAttempts: 10,
            notifyOnReconnectFailure: true,
            heartbeatInterval: 20000,
            heartbeatTimeout: 10000,
            heartbeatMessage: { type: 'PING' },
            ...options
        };
        this.socket = null;
        this.handlers = new Map();
        this.globalHandlers = { open: new Set(), close: new Set(), error: new Set() };
        this.pendingRequests = new Map();
        this.waiters = new Set();
        this.reconnectAttempts = 0;
        this.isExplicitlyClosed = false;
        this.onOnline = () => {
            if (this.isExplicitlyClosed) return;
            if (this.isConnected()) this.ping(this.socket);
            else this.connect();
        };
    }

    isConnected() {
        return this.socket?.readyState === WebSocket.OPEN;
    }

    connect() {
        if (this.isConnected() || this.socket?.readyState === WebSocket.CONNECTING) return;
        this.isExplicitlyClosed = false;
        window.addEventListener('online', this.onOnline);
        if (this.socket) this.disconnected(this.socket);
        if (this.socket || this.isExplicitlyClosed) return;
        clearTimeout(this.reconnectTimer);
        try {
            const token = typeof this.token === 'function' ? this.token() : this.token;
            const socket = new WebSocket(this.url, token ? [token] : []);
            this.socket = socket;
            this.connectTimer = setTimeout(() => this.disconnected(socket), this.options.connectTimeout);
            socket.onopen = event => {
                if (this.socket !== socket) return;
                clearTimeout(this.connectTimer);
                this.scheduleHeartbeat(socket);
                this.settleWaiters();
                this.emitGlobal('open', event);
            };
            socket.onmessage = event => {
                if (this.socket !== socket) return;
                // 即使有代理在握手成功后立即断开，也要保留退避，直到真正收到数据。
                this.reconnectAttempts = 0;
                if (this.heartbeatDeadline != null) {
                    clearTimeout(this.heartbeatDeadline);
                    this.heartbeatDeadline = null;
                    this.scheduleHeartbeat(socket);
                }
                this.receive(event.data);
            };
            socket.onclose = event => this.disconnected(socket, event);
            socket.onerror = event => {
                if (this.socket !== socket) return;
                this.emitGlobal('error', event);
                this.disconnected(socket, event);
            };
        } catch (error) {
            this.emitGlobal('error', error);
            this.disconnected(this.socket, error);
        }
    }

    // 多个会话共享一次握手，主动发送时无需等到下一轮自动重连。
    whenOpen(timeoutMs = 5000) {
        if (this.isConnected()) return Promise.resolve(this);
        if (this.isExplicitlyClosed) return Promise.reject(new Error('WebSocket is closed'));
        if (this.socket && this.socket.readyState !== WebSocket.CONNECTING) this.disconnected(this.socket);
        return new Promise((resolve, reject) => {
            const waiter = { resolve, reject };
            waiter.timer = setTimeout(() => {
                this.waiters.delete(waiter);
                reject(new Error('WebSocket connect timeout'));
            }, timeoutMs);
            this.waiters.add(waiter);
            this.connect();
        });
    }

    settleWaiters(error) {
        for (const waiter of this.waiters) {
            clearTimeout(waiter.timer);
            if (error) waiter.reject(error);
            else waiter.resolve(this);
        }
        this.waiters.clear();
    }

    disconnected(socket, event) {
        if (socket !== this.socket) return;
        this.socket = null;
        clearTimeout(this.connectTimer);
        clearTimeout(this.heartbeatTimer);
        clearTimeout(this.heartbeatDeadline);
        this.heartbeatDeadline = null;
        clearTimeout(this.reconnectTimer);
        const error = new Error('WebSocket disconnected');
        this.settleWaiters(error);
        for (const pending of this.pendingRequests.values()) {
            clearTimeout(pending.timeoutTimer);
            pending.reject(error);
        }
        this.pendingRequests.clear();
        if (socket && socket.readyState < WebSocket.CLOSING) socket.close();
        if (this.isExplicitlyClosed) return;
        this.emitGlobal('close', event);
        if (this.socket || this.isExplicitlyClosed) return;
        const options = this.options;
        if (this.reconnectAttempts >= options.maxReconnectAttempts) {
            if (options.notifyOnReconnectFailure) notify.error('网络连接已断开，请检查网络后重试');
            return;
        }
        const backoff = Math.min(options.maxReconnectInterval, options.reconnectInterval * 2 ** this.reconnectAttempts++);
        const delay = backoff * (0.75 + Math.random() * 0.25);
        this.reconnectTimer = setTimeout(() => this.connect(), delay);
    }

    scheduleHeartbeat(socket) {
        this.heartbeatTimer = setTimeout(() => this.ping(socket), this.options.heartbeatInterval);
    }

    ping(socket) {
        if (this.socket !== socket || this.heartbeatDeadline != null) return;
        clearTimeout(this.heartbeatTimer);
        this.heartbeatDeadline = setTimeout(() => this.disconnected(socket), this.options.heartbeatTimeout);
        if (!this.write(JSON.stringify(this.options.heartbeatMessage))) this.disconnected(socket);
    }

    receive(raw) {
        if (raw === 'PONG') return;
        let message;
        try {
            message = JSON.parse(raw);
        } catch {
            console.warn('Invalid WebSocket message');
            return;
        }
        if (!message?.type) return;
        const pending = this.pendingRequests.get(message.requestId);
        if (pending) {
            this.pendingRequests.delete(message.requestId);
            clearTimeout(pending.timeoutTimer);
            pending.resolve(message.data);
            return;
        }
        this.emit(message.type, message.data);
    }

    on(type, callback) {
        if (!this.handlers.has(type)) this.handlers.set(type, new Set());
        this.handlers.get(type).add(callback);
    }

    off(type, callback) {
        if (callback) this.handlers.get(type)?.delete(callback);
        else this.handlers.delete(type);
    }

    emit(type, data) {
        this.dispatch(this.handlers.get(type), data);
    }

    onOpen(callback) { this.globalHandlers.open.add(callback); }
    onClose(callback) { this.globalHandlers.close.add(callback); }
    onError(callback) { this.globalHandlers.error.add(callback); }

    emitGlobal(event, data) {
        this.dispatch(this.globalHandlers[event], data);
    }

    dispatch(handlers, data) {
        handlers?.forEach(callback => {
            try { callback(data); }
            catch (error) { console.error('WebSocket handler failed', error); }
        });
    }

    // 返回失败的命令不能在重连后重放，尤其是提交问题、停止和批准生成等写操作。
    write(message) {
        const socket = this.socket;
        if (!this.isConnected()) return false;
        try {
            socket.send(message);
            return true;
        } catch (error) {
            this.emitGlobal('error', error);
            this.disconnected(socket, error);
            return false;
        }
    }

    send(type, data) {
        return this.write(JSON.stringify({ type, data }));
    }

    sendWithAck(type, data, { timeoutMs = 4000 } = {}) {
        if (!this.isConnected()) return Promise.reject(new Error('WebSocket is not connected'));
        return new Promise((resolve, reject) => {
            const requestId = globalThis.crypto?.randomUUID?.() ?? `req_${Date.now()}_${Math.random().toString(36).slice(2)}`;
            const message = JSON.stringify({ type, data, requestId });
            const timeoutTimer = setTimeout(() => {
                this.pendingRequests.delete(requestId);
                reject(new Error(`ACK timeout after ${timeoutMs}ms for ${type}`));
            }, timeoutMs);
            this.pendingRequests.set(requestId, { resolve, reject, timeoutTimer });
            if (!this.write(message)) {
                this.pendingRequests.delete(requestId);
                clearTimeout(timeoutTimer);
                reject(new Error('WebSocket send failed'));
            }
        });
    }

    close() {
        this.isExplicitlyClosed = true;
        window.removeEventListener('online', this.onOnline);
        this.disconnected(this.socket);
    }
}
