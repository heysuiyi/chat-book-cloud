import { nextTick, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { API_CONFIG } from '@/config/index.js';
import { getChatHistory, getConversationPreviews } from '@/views/chat/_domain/chat.js';
import { getFriendList } from '@/views/user/_domain/user.js';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';

export function useChatLogic() {
    const friends = ref([]);
    const friendsLoading = ref(false);
    const friendsFailed = ref(false);
    const messages = ref([]);
    const historyLoading = ref(false);
    const historyFailed = ref(false);
    const selectedFriend = ref(null);
    const messageList = ref(null);
    const newMessage = ref('');
    const connected = ref(false);
    let socket;
    let historyRequest = 0;
    let localMessageId = 0;

    async function loadFriends() {
        friendsLoading.value = true;
        friendsFailed.value = false;
        try {
            friends.value = await getFriendList() || [];
        } catch {
            friendsFailed.value = true;
        } finally {
            friendsLoading.value = false;
        }
        if (!friends.value.length) return;

        try {
            const previews = await getConversationPreviews(friends.value.map(friend => friend.userId));
            const byUserId = new Map((previews || []).map(preview => [preview.userId, preview]));
            for (const friend of friends.value) {
                const preview = byUserId.get(friend.userId);
                if (preview && !friend.lastTime) setPreview(friend, preview.content, preview.sentTime);
            }
        } catch {
            // The conversation list remains usable without previews.
        }
    }

    async function selectFriend(friend) {
        if (selectedFriend.value?.userId === friend.userId && !historyFailed.value) return;
        const request = ++historyRequest;
        messages.value = [];
        selectedFriend.value = friend;
        historyLoading.value = true;
        historyFailed.value = false;

        try {
            const result = await getChatHistory(friend.userId, 1, 50);
            if (request !== historyRequest) return;
            const history = Array.isArray(result) ? result : result?.data || [];
            const currentUser = localStorage.getItem('userId');
            const historyRows = [...history].reverse().map(message => {
                const sender = message.sender || (String(message.senderId) === currentUser ? 'self' : 'other');
                return {
                    id: message.id,
                    sender,
                    content: message.content,
                    name: message.senderUsername || friend.username,
                    avatar: message.senderPhoto || (sender === 'self' ? localStorage.getItem('avatar') : friend.photo)
                };
            });
            messages.value = [...historyRows, ...messages.value];
            scrollToBottom();
        } catch {
            if (request === historyRequest) historyFailed.value = true;
        } finally {
            if (request === historyRequest) historyLoading.value = false;
        }
    }

    function closeConversation() {
        historyRequest++;
        selectedFriend.value = null;
        messages.value = [];
        historyLoading.value = false;
        historyFailed.value = false;
    }

    async function scrollToBottom() {
        await nextTick();
        const viewport = messageList.value;
        if (viewport) viewport.scrollTop = viewport.scrollHeight;
    }

    function setPreview(friend, content, sentTime = new Date().toISOString()) {
        friend.lastChat = content;
        friend.lastTime = sentTime;
    }

    function appendMessage(sender, content, friend) {
        messages.value.push({
            id: 'local-' + ++localMessageId,
            sender,
            content,
            name: friend.username,
            avatar: sender === 'self' ? localStorage.getItem('avatar') : friend.photo
        });
        scrollToBottom();
    }

    function handleIncoming(data) {
        const friend = friends.value.find(item => String(item.userId) === String(data?.from));
        if (!friend) return;
        setPreview(friend, data.content, data.sentTime);
        if (selectedFriend.value?.userId === friend.userId) appendMessage('other', data.content, friend);
    }

    function initChat() {
        const address = formatWsUrl(API_CONFIG.baseURL || '/');
        socket = new SocketService(address + '/api/chat/ws', localStorage.getItem('token'));
        socket.onOpen(() => { connected.value = true; });
        socket.onClose(() => { connected.value = false; });
        socket.on('CHAT', handleIncoming);
        socket.on('chat', handleIncoming);
        socket.on('SYSTEM', (data) => ElMessage.success(data));
        socket.on('ERROR', (data) => ElMessage.error(data));
        socket.connect();
        loadFriends();
    }

    function sendMessage() {
        const content = newMessage.value;
        const friend = selectedFriend.value;
        if (!friend || !content.trim()) return;
        if (!socket?.isConnected()) {
            ElMessage.error('连接未就绪，请稍后重试');
            return;
        }
        if (!socket.send('chat', { to: String(friend.userId), content, msgType: 'TEXT' })) return;
        appendMessage('self', content, friend);
        setPreview(friend, content);
        newMessage.value = '';
    }

    function destroyChat() {
        historyRequest++;
        socket?.close();
    }

    return {
        friends, friendsLoading, friendsFailed, messages, historyLoading, historyFailed, selectedFriend,
        messageList, newMessage, connected, loadFriends, selectFriend, closeConversation, sendMessage, initChat, destroyChat
    };
}
