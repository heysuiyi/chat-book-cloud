import request from '@/utils/http.js';

export function getChatHistory(targetUserId, page = 1, size = 50, beforeId) {
    return request.get('/chat/messages', { params: { targetUserId, page, size, beforeId } });
}

export function getUnreadCount() {
    return request.get('/chat/unread/count');
}

export function markAsRead(targetUserId, throughId) {
    return request.put('/chat/messages/read', null, { params: { targetUserId, throughId } });
}

export function getConversationPreviews(targetUserIds) {
    return request.post('/chat/messages/previews', targetUserIds);
}
