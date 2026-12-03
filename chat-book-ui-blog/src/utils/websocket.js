import { notify } from '@/utils/feedback.js';

/**
 * 格式化 WebSocket URL
 * 处理 http/https 替换和相对路径转换
 * @param {string} baseUrl - 基础 URL
 * @returns {string} WebSocket URL (无尾部斜杠)
 */
export const formatWsUrl = (baseUrl) => {
    if (!baseUrl) return '';

    let url = baseUrl;

    // 处理以 http/https 开头的绝对路径
    if (url.startsWith('http')) {
        url = url.replace(/^http/, 'ws').replace(/^https/, 'wss');
    }
    // 处理以 / 开头的相对路径
    else if (url.startsWith('/')) {
        const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
        const host = window.location.host;
        url = `${protocol}//${host}${url}`;
    }

    // 移除尾部斜杠
    if (url.endsWith('/')) {
        url = url.slice(0, -1);
    }

    return url;
};

export default class SocketService {
    /**
     * @param {string} url - WebSocket URL
     * @param {string|Function} token - Authentication token or a function that reads the latest token
     * @param {object} options - Configuration options
     */
    constructor(url, token, options = {}) {
        this.url = url;
        this.token = token;
        this.socket = null;

        // 1. Multiple listeners support: Map<string, Set<Function>>
        this.handlers = new Map();

        // Global event listeners
        this.globalHandlers = {
            open: new Set(),
            close: new Set(),
            error: new Set()
        };

        // Configuration with defaults
        this.options = Object.assign({
            reconnectInterval: 3000,     // 3s between reconnection attempts
            maxReconnectAttempts: 10,    // Maximum number of reconnection attempts
            notifyOnReconnectFailure: true,
            heartbeatInterval: 30000,    // 30s heartbeat interval
            heartbeatMessage: { type: 'PING' } // Heartbeat payload
        }, options);

        // State management
        this.reconnectAttempts = 0;
        this.isExplicitlyClosed = false; // Flag to check if closed by user
        this.messageQueue = [];          // 3. Message queue for buffering
        this.heartbeatTimer = null;      // Timer for heartbeat
        this.reconnectTimer = null;      // Timer for reconnection

        // Pending ACK requests for sendWithAck: Map<requestId, { resolve, reject, type }>
        this.pendingRequests = new Map();
    }

    /**
     * Establish WebSocket connection
     */
    connect() {
        if (this.socket && (this.socket.readyState === WebSocket.OPEN || this.socket.readyState === WebSocket.CONNECTING)) {
            console.log('WebSocket is already connecting or connected');
            return;
        }

        console.log(`Connecting to WebSocket: ${this.url}`);
        const token = typeof this.token === 'function' ? this.token() : this.token;
        const protocols = token ? [token] : [];

        try {
            this.socket = new WebSocket(this.url, protocols);
            this.bindEvents();
        } catch (e) {
            console.error('WebSocket connection creation failed:', e);
            this.handleReconnect();
        }
    }

    /**
     * Bind WebSocket internal events
     */
    bindEvents() {
        this.socket.onopen = (event) => {
            console.log(`WebSocket connected to ${this.url}`);
            this.reconnectAttempts = 0; // Reset reconnection attempts
            this.startHeartbeat();      // 4. Start heartbeat
            this.flushQueue();          // 3. Flush buffered messages
            this.emitGlobal('open', event);
        };

        this.socket.onmessage = (event) => {
            // Reset heartbeat or activity timer if needed (optional)
            try {
                // Ignore empty or keep-alive responses if necessary
                if (event.data === 'PONG') return;

                const message = JSON.parse(event.data);

                // Check if this is a response to a pending sendWithAck request
                if (message.requestId && this.pendingRequests.has(message.requestId)) {
                    const pending = this.pendingRequests.get(message.requestId);
                    this.pendingRequests.delete(message.requestId);
                    clearTimeout(pending.timeoutTimer);
                    // Resolve with the data portion
                    pending.resolve(message.data);
                    return; // Don't emit to regular handlers for ACK responses
                }

                // Dispatch to registered handlers (passes message.data for backward compat)
                this.emit(message.type, message.data);
            } catch (error) {
                console.error('Error parsing WebSocket message:', error);
            }
        };

        this.socket.onclose = (event) => {
            console.log('WebSocket disconnected', event);
            this.stopHeartbeat();
            this.emitGlobal('close', event);

            // 2. Auto-reconnection logic
            if (!this.isExplicitlyClosed) {
                this.handleReconnect();
            }
        };

        this.socket.onerror = (error) => {
            console.error('WebSocket error:', error);
            this.emitGlobal('error', error);
        };
    }

    /**
     * Handle reconnection with backoff or simple interval
     */
    handleReconnect() {
        if (this.reconnectAttempts < this.options.maxReconnectAttempts) {
            this.reconnectAttempts++;
            console.log(`Attempting to reconnect (${this.reconnectAttempts}/${this.options.maxReconnectAttempts}) in ${this.options.reconnectInterval}ms...`);

            if (this.reconnectTimer) clearTimeout(this.reconnectTimer);

            this.reconnectTimer = setTimeout(() => {
                this.connect();
            }, this.options.reconnectInterval);
        } else {
            console.error('WebSocket reconnection failed: Max attempts reached.');
            if (this.options.notifyOnReconnectFailure) notify.error('网络连接已断开，请刷新页面重试');
        }
    }

    /**
     * Register a handler for a specific message type
     * Supports multiple listeners per type
     */
    on(type, callback) {
        if (!this.handlers.has(type)) {
            this.handlers.set(type, new Set());
        }
        this.handlers.get(type).add(callback);
    }

    /**
     * Remove a handler or all handlers for a type
     */
    off(type, callback) {
        if (this.handlers.has(type)) {
            if (callback) {
                this.handlers.get(type).delete(callback);
            } else {
                this.handlers.delete(type);
            }
        }
    }

    /**
     * Emit data to all registered listeners for a type
     */
    emit(type, data) {
        if (this.handlers.has(type)) {
            this.handlers.get(type).forEach(callback => {
                try {
                    callback(data);
                } catch (e) {
                    console.error(`Error in WebSocket handler for type ${type}:`, e);
                }
            });
        }
    }

    // Global event registration helpers
    onOpen(callback) { this.globalHandlers.open.add(callback); }
    onClose(callback) { this.globalHandlers.close.add(callback); }
    onError(callback) { this.globalHandlers.error.add(callback); }

    // Global event emitter
    emitGlobal(event, data) {
        this.globalHandlers[event].forEach(cb => {
            try { cb(data); } catch (e) { console.error(e); }
        });
    }

    /**
     * Send message
     * If not connected, queues the message
     */
    send(type, data) {
        let finalMessage;
        if (data !== undefined && data !== null) {
            finalMessage = { type, data };
        } else {
            finalMessage = { type };
        }

        const message = JSON.stringify(finalMessage);

        if (this.socket && this.socket.readyState === WebSocket.OPEN) {
            this.socket.send(message);
            return true;
        } else {
            console.warn('WebSocket is not open. Message queued.');
            this.messageQueue.push(message);

            // If connection is dead but not detected, try to reconnect?
            // Usually onclose handles this, but if in 'zombie' state,
            // sending might fail or buffer.
            // If completely closed/null, trigger connect if not explicitly closed?
            if (!this.socket || this.socket.readyState === WebSocket.CLOSED) {
                if (!this.isExplicitlyClosed) this.connect();
            }
            return false;
        }
    }

    /**
     * Send message with ACK support
     * @param {string} type - Message type
     * @param {object} data - Message data
     * @param {object} options - Options
     * @param {number} options.timeoutMs - Timeout in milliseconds (default: 4000)
     * @returns {Promise<object>} Resolves with response data on ACK, rejects on timeout
     */
    sendWithAck(type, data, options = {}) {
        const { timeoutMs = 4000 } = options;

        return new Promise((resolve, reject) => {
            if (!this.socket || this.socket.readyState !== WebSocket.OPEN) {
                reject(new Error('WebSocket is not connected'));
                return;
            }

            const requestId = `req_${Date.now()}_${Math.random().toString(36).slice(2, 9)}`;
            const finalMessage = { type, data, requestId };
            const message = JSON.stringify(finalMessage);

            // Set up timeout
            const timeoutTimer = setTimeout(() => {
                this.pendingRequests.delete(requestId);
                reject(new Error(`ACK timeout after ${timeoutMs}ms for ${type}`));
            }, timeoutMs);

            // Store the pending request
            this.pendingRequests.set(requestId, { resolve, reject, type, timeoutTimer });

            // Send message
            try {
                this.socket.send(message);
            } catch (e) {
                clearTimeout(timeoutTimer);
                this.pendingRequests.delete(requestId);
                reject(e);
            }
        });
    }

    /**
     * Flush queued messages
     */
    flushQueue() {
        while (this.messageQueue.length > 0) {
            if (this.socket && this.socket.readyState === WebSocket.OPEN) {
                const message = this.messageQueue.shift();
                this.socket.send(message);
            } else {
                break;
            }
        }
    }

    /**
     * Start heartbeat mechanism to keep connection alive and detect zombies
     */
    startHeartbeat() {
        this.stopHeartbeat();
        this.heartbeatTimer = setInterval(() => {
            if (this.socket && this.socket.readyState === WebSocket.OPEN) {
                // Send heartbeat message
                // Using a try-catch in case send fails synchronously
                try {
                    this.socket.send(JSON.stringify(this.options.heartbeatMessage));
                } catch (e) {
                    console.error('Heartbeat send failed:', e);
                    // If send fails, it might mean the socket is broken
                    // We can trigger reconnect if needed, or let onerror/onclose handle it
                }
            }
        }, this.options.heartbeatInterval);
    }

    stopHeartbeat() {
        if (this.heartbeatTimer) {
            clearInterval(this.heartbeatTimer);
            this.heartbeatTimer = null;
        }
    }

    /**
     * Close the connection manually
     */
    close() {
        this.isExplicitlyClosed = true;
        this.stopHeartbeat();
        if (this.reconnectTimer) clearTimeout(this.reconnectTimer);

        if (this.socket) {
            this.socket.close();
            this.socket = null;
        }
    }

    /**
     * Check if connected
     */
    isConnected() {
        return this.socket && this.socket.readyState === WebSocket.OPEN;
    }
}
