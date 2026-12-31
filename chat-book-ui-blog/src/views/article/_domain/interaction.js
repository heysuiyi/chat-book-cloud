import request from '@/utils/http.js'

export function getHistory(page, size) {
    return request.get('/interaction/foot/history-page', { params: { page, size } });
}

function articleAction(path) {
    return (articleId) => request.post(path, null, { params: { articleId } });
}

export const updateCollection = articleAction('/interaction/foot/collection');
export const updatePraise = articleAction('/interaction/foot/praise');
export const recordArticleBrowse = articleAction('/interaction/foot/browse-with-count');

/** @param {{ articleId: number, parentId?: number, content: string }} params */
export function saveReview(params) {
    return request.post(`/interaction/review/save`, params);
}

export function retryReading(commentId) {
    return request.post(`/interaction/review/${commentId}/reading/retry`);
}

export function getNotifications() {
    return request.get(`/interaction/foot/getNotifications`);
}

export function getByArticleId(articleId) {
    return request.get(`/interaction/review/getByArticleId?articleId=${articleId}`);
}

// 逆序入栈，保证时间相同时仍按原树的先序排列。每条回复只解析一次时间。
export function flattenCommentChildren(nodes, parentName) {
    if (!nodes?.length) return [];
    const stack = [];
    const replies = [];
    function pushChildren(items, parent) {
        for (let i = items.length - 1; i >= 0; i--) stack.push({ node: items[i], parent });
    }

    pushChildren(nodes, parentName);
    while (stack.length) {
        const { node, parent } = stack.pop();
        const { children, ...reply } = node;
        if (!reply.replyToUser && parent) reply.replyToUser = parent;
        replies.push({ reply, time: new Date(reply.createTime).getTime() });
        if (children?.length) pushChildren(children, reply.username);
    }
    return replies.sort((a, b) => a.time - b.time).map(item => item.reply);
}
