// @vitest-environment jsdom
import { flushPromises } from '@vue/test-utils';
import { ref } from 'vue';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { notify } from '@/utils/feedback.js';
import { getChatHistory, getConversationPreviews, markAsRead } from '@/views/chat/_domain/chat.js';
import { getFriendList } from '@/views/user/_domain/user.js';
import { useChatLogic } from './useChatLogic.js';

const transport = vi.hoisted(() => ({
    sendWithAck: vi.fn(),
    listeners: new Map()
}));

vi.mock('@/utils/websocket.js', () => ({
    formatWsUrl: () => 'ws://localhost',
    default: class {
        onOpen() {}
        onClose() {}
        on(type, handler) { transport.listeners.set(type, handler); }
        connect() {}
        close() {}
        isConnected() { return true; }
        sendWithAck(...args) { return transport.sendWithAck(...args); }
    }
}));
vi.mock('@/utils/feedback.js', () => ({ notify: { error: vi.fn() } }));
vi.mock('@/views/chat/_domain/chat.js', () => ({
    getChatHistory: vi.fn(),
    getConversationPreviews: vi.fn(),
    markAsRead: vi.fn()
}));
vi.mock('@/views/user/_domain/user.js', () => ({ getFriendList: vi.fn() }));

describe('friend conversations', () => {
    let chat;
    const conversationVisible = ref(true);
    const refreshChatUnread = vi.fn();
    const incoming = { id: 42, from: '12', to: '7', content: 'hello', sentTime: '2026-12-03T08:30:00' };

    beforeEach(async () => {
        vi.resetAllMocks();
        vi.spyOn(document, 'hidden', 'get').mockReturnValue(false);
        getFriendList.mockResolvedValue([{ userId: 12, username: 'A' }, { userId: 15, username: 'B' }]);
        getConversationPreviews.mockResolvedValue([]);
        getChatHistory.mockResolvedValue([]);
        conversationVisible.value = true;
        chat = useChatLogic(conversationVisible, refreshChatUnread);
        chat.initChat();
        chat.messageList.value = { scrollTop: 0, scrollHeight: 100, clientHeight: 100 };
        await flushPromises();
    });

    afterEach(() => {
        chat.destroyChat();
        transport.listeners.clear();
        vi.restoreAllMocks();
    });

    it('keeps a rejected draft and displays only acknowledged sends', async () => {
        await chat.selectFriend(chat.friends.value[0]);
        chat.newMessage.value = ' hello ';
        transport.sendWithAck.mockResolvedValueOnce({ code: 400, msg: '好友关系已解除' });
        const rejected = chat.sendMessage();
        expect(chat.messages.value).toEqual([]);
        await rejected;
        expect(chat.newMessage.value).toBe(' hello ');
        expect(notify.error).toHaveBeenCalledWith('好友关系已解除');

        transport.sendWithAck.mockResolvedValueOnce({
            code: 200,
            data: { ...incoming, id: 43, from: '7', to: '12' }
        });
        await chat.sendMessage();
        expect(transport.sendWithAck).toHaveBeenLastCalledWith(
            'CHAT', { to: '12', content: 'hello', msgType: 'TEXT' }, { timeoutMs: 10000 }
        );
        expect(chat.messages.value).toMatchObject([{ id: 43, sender: 'self' }]);
        expect(chat.newMessage.value).toBe('');
    });

    it('merges a live message with pending history and marks only the loaded conversation', async () => {
        let finishHistory;
        getChatHistory.mockReturnValueOnce(new Promise(resolve => { finishHistory = resolve; }));
        const selecting = chat.selectFriend(chat.friends.value[0]);
        transport.listeners.get('CHAT')(incoming);
        transport.listeners.get('CHAT')({ ...incoming, id: 44, from: '15' });
        expect(refreshChatUnread).toHaveBeenCalledTimes(2);
        expect(markAsRead).not.toHaveBeenCalled();

        finishHistory([{ ...incoming, senderId: 12, sender: 'other' }]);
        await selecting;
        await flushPromises();
        expect(chat.messages.value).toMatchObject([{ id: 42, sender: 'other' }]);
        expect(markAsRead).toHaveBeenCalledExactlyOnceWith(12, 42);
        expect(refreshChatUnread).toHaveBeenCalledTimes(3);
        expect(chat.friends.value.map(friend => friend.userId)).toEqual([15, 12]);
    });

    it('marks messages as read only after returning to the conversation pane', async () => {
        await chat.selectFriend(chat.friends.value[0]);
        conversationVisible.value = false;
        transport.listeners.get('CHAT')(incoming);
        await flushPromises();
        expect(chat.messages.value).toMatchObject([{ id: 42, sender: 'other' }]);
        expect(markAsRead).not.toHaveBeenCalled();

        conversationVisible.value = true;
        await chat.jumpToLatest();
        expect(markAsRead).toHaveBeenCalledExactlyOnceWith(12, 42);
    });
});
