import { computed, nextTick, ref } from 'vue';
import { notify } from '@/utils/feedback.js';
import { API_CONFIG } from '@/config/index.js';
import { getChatHistory, getConversationPreviews, markAsRead } from '@/views/chat/_domain/chat.js';
import { getFriendList } from '@/views/user/_domain/user.js';
import { getAccessToken } from '@/utils/token.js';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';

const HISTORY_SIZE = 50;

export function useChatLogic(conversationVisible = ref(true), refreshChatUnread) {
    const contacts = ref([]);
    const friends = computed(() => [...contacts.value].sort(
        (first, second) => (second.lastMessageId || 0) - (first.lastMessageId || 0)
    ));
    const friendsLoading = ref(false);
    const friendsFailed = ref(false);
    const messages = ref([]);
    const historyLoading = ref(false);
    const historyFailed = ref(false);
    const olderLoading = ref(false);
    const hasOlder = ref(false);
    const selectedFriend = ref(null);
    const messageList = ref(null);
    const awayFromLatest = ref(false);
    const drafts = ref(new Map());
    const newMessage = computed({
        get: () => drafts.value.get(selectedFriend.value?.userId) || '',
        set: content => drafts.value.set(selectedFriend.value.userId, content)
    });
    const connected = ref(false);
    const sending = ref(false);
    const readThrough = new Map();
    const readsInFlight = new Set();
    let socket;
    let disposed = false;
    let historyRequest = 0;
    let olderCursor;
    let previewsLoading = false;
    let previewsDirty = false;

    async function loadFriends() {
        if (disposed || friendsLoading.value) return;
        friendsLoading.value = true;
        friendsFailed.value = false;
        try {
            const result = await getFriendList();
            if (disposed) return;
            const previous = new Map(contacts.value.map(friend => [friend.userId, friend]));
            contacts.value = (result || []).map(friend => ({ ...previous.get(friend.userId), ...friend }));
            if (selectedFriend.value) {
                const current = contacts.value.find(friend => friend.userId === selectedFriend.value.userId);
                if (current) selectedFriend.value = current;
                else closeConversation();
            }
            refreshPreviews();
        } catch {
            if (!disposed) friendsFailed.value = true;
        } finally {
            friendsLoading.value = false;
        }
    }

    async function refreshPreviews() {
        previewsDirty = true;
        if (disposed || previewsLoading) return;
        previewsLoading = true;
        try {
            while (previewsDirty && !disposed && contacts.value.length) {
                previewsDirty = false;
                const previews = await getConversationPreviews(contacts.value.map(friend => friend.userId));
                if (disposed) return;
                const byUserId = new Map((previews || []).map(preview => [preview.userId, preview]));
                for (const friend of contacts.value) {
                    const preview = byUserId.get(friend.userId);
                    if (!preview) continue;
                    setPreview(friend, preview);
                    friend.unreadCount = preview.unreadCount;
                }
            }
        } catch {
            // Live messages and history remain available if previews cannot be refreshed.
        } finally {
            previewsLoading = false;
        }
    }

    function setPreview(friend, { messageId, content, sentTime }) {
        if (messageId < (friend.lastMessageId || 0)) return;
        friend.lastMessageId = messageId;
        friend.lastChat = content;
        friend.lastTime = sentTime;
    }

    function mergeMessages(rows, friend) {
        const byId = new Map(messages.value.map(message => [message.id, message]));
        for (const row of rows) {
            const sender = row.sender || (String(row.senderId ?? row.from) === String(friend.userId) ? 'other' : 'self');
            byId.set(row.id, {
                id: row.id,
                sender,
                content: row.content,
                sentTime: row.sentTime,
                name: row.senderUsername || friend.username,
                avatar: row.senderPhoto || (sender === 'other' ? friend.photo : undefined)
            });
        }
        messages.value = [...byId.values()].sort((first, second) => first.id - second.id);
    }

    async function selectFriend(friend, refresh = false) {
        if (selectedFriend.value?.userId === friend.userId && !refresh && !historyFailed.value) return;
        closeConversation();
        const request = historyRequest;
        selectedFriend.value = friend;
        historyLoading.value = true;
        try {
            const rows = await getChatHistory(friend.userId, 1, HISTORY_SIZE);
            if (request !== historyRequest) return;
            mergeMessages(rows, friend);
            olderCursor = rows.at(-1)?.id;
            hasOlder.value = rows.length === HISTORY_SIZE;
        } catch {
            if (request === historyRequest) historyFailed.value = true;
        } finally {
            if (request === historyRequest) {
                historyLoading.value = false;
                await scrollToBottom(request);
            }
        }
    }

    async function loadOlderMessages() {
        if (!hasOlder.value || olderLoading.value) return;
        const friend = selectedFriend.value;
        const request = historyRequest;
        olderLoading.value = true;
        try {
            const rows = await getChatHistory(friend.userId, 1, HISTORY_SIZE, olderCursor);
            if (request !== historyRequest) return;
            const viewport = messageList.value;
            const bottomOffset = viewport.scrollHeight - viewport.scrollTop;
            mergeMessages(rows, friend);
            olderCursor = rows.at(-1)?.id;
            hasOlder.value = rows.length === HISTORY_SIZE;
            await nextTick();
            if (request === historyRequest) viewport.scrollTop = viewport.scrollHeight - bottomOffset;
        } catch {
            // The HTTP client reports the error and the load button remains available.
        } finally {
            if (request === historyRequest) olderLoading.value = false;
        }
    }

    function closeConversation() {
        historyRequest++;
        selectedFriend.value = null;
        messages.value = [];
        historyLoading.value = false;
        historyFailed.value = false;
        hasOlder.value = false;
        olderLoading.value = false;
        awayFromLatest.value = false;
        olderCursor = undefined;
    }

    function isAtBottom() {
        const viewport = messageList.value;
        return viewport && viewport.scrollHeight - viewport.scrollTop - viewport.clientHeight <= 24;
    }

    async function scrollToBottom(request) {
        await nextTick();
        const viewport = messageList.value;
        if (request === historyRequest && viewport && conversationVisible.value) {
            viewport.scrollTop = viewport.scrollHeight;
            handleMessageScroll();
        }
    }

    function handleMessageScroll() {
        if (!conversationVisible.value) return;
        awayFromLatest.value = Boolean(messageList.value) && !isAtBottom();
        markVisibleMessages();
    }

    function jumpToLatest() {
        return scrollToBottom(historyRequest);
    }

    async function markVisibleMessages() {
        const userId = selectedFriend.value?.userId;
        if (disposed || !conversationVisible.value || !userId || document.hidden || historyLoading.value
            || !isAtBottom() || readsInFlight.has(userId)) return;
        const throughId = messages.value.findLast(message => message.sender === 'other')?.id;
        if (!throughId || throughId <= (readThrough.get(userId) || 0)) return;
        readsInFlight.add(userId);
        try {
            await markAsRead(userId, throughId);
            readThrough.set(userId, throughId);
        } catch {
            return;
        } finally {
            readsInFlight.delete(userId);
        }
        refreshPreviews();
        refreshChatUnread?.();
        markVisibleMessages();
    }

    function applyDelivered(friend, data, sender) {
        setPreview(friend, { ...data, messageId: data.id });
        if (selectedFriend.value?.userId !== friend.userId) return;
        const request = historyRequest;
        const followLatest = sender === 'self' || isAtBottom();
        mergeMessages([{ ...data, sender }], friend);
        if (followLatest) scrollToBottom(request);
    }

    function handleIncoming(data) {
        if (!data?.id) return;
        refreshChatUnread?.();
        const friend = contacts.value.find(item => String(item.userId) === String(data.from));
        if (!friend) {
            loadFriends();
            return;
        }
        applyDelivered(friend, data, 'other');
        refreshPreviews();
    }

    function initChat() {
        const address = formatWsUrl(API_CONFIG.baseURL || '/');
        socket = new SocketService(address + '/api/chat/ws', getAccessToken);
        socket.onOpen(() => {
            connected.value = true;
            refreshChatUnread?.();
            if (selectedFriend.value) selectFriend(selectedFriend.value, true);
            if (contacts.value.length || friendsFailed.value) loadFriends();
        });
        socket.onClose(() => { connected.value = false; });
        socket.on('CHAT', handleIncoming);
        socket.on('chat', handleIncoming);
        socket.on('ERROR', data => notify.error(data));
        document.addEventListener('visibilitychange', markVisibleMessages);
        socket.connect();
        loadFriends();
    }

    async function sendMessage() {
        const draft = newMessage.value;
        const content = draft.trim();
        const friend = selectedFriend.value;
        if (!friend || !content || sending.value) return;
        if (!socket?.isConnected()) {
            notify.error('连接未就绪，请稍后重试');
            return;
        }
        sending.value = true;
        try {
            const result = await socket.sendWithAck('CHAT', { to: String(friend.userId), content, msgType: 'TEXT' },
                { timeoutMs: 10000 });
            if (disposed) return;
            if (result?.code !== 200) {
                notify.error(result?.msg || '消息发送失败');
                loadFriends();
                return;
            }
            if (drafts.value.get(friend.userId) === draft) drafts.value.delete(friend.userId);
            const current = contacts.value.find(item => item.userId === friend.userId);
            if (current) applyDelivered(current, result.data, 'self');
            refreshPreviews();
        } catch {
            if (!disposed) {
                notify.error('未收到发送确认，请查看聊天记录后再试');
                if (selectedFriend.value?.userId === friend.userId) selectFriend(selectedFriend.value, true);
            }
        } finally {
            sending.value = false;
        }
    }

    function destroyChat() {
        disposed = true;
        historyRequest++;
        document.removeEventListener('visibilitychange', markVisibleMessages);
        socket?.close();
    }

    return {
        friends, friendsLoading, friendsFailed, messages, historyLoading, historyFailed, selectedFriend,
        messageList, newMessage, connected, sending, hasOlder, olderLoading, loadFriends, selectFriend,
        closeConversation, loadOlderMessages, awayFromLatest, handleMessageScroll, jumpToLatest, sendMessage, initChat, destroyChat
    };
}
