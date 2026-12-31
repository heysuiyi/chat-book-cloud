import request from '@/utils/http.js'

/**
 * 获取用户浏览记录
 * @param {string} page
 * @param {string} size
 * @returns
 */
export function getHistory(page, size) {
    return request.get('/interaction/foot/history-page', { params: { page, size } });
}

/**
 * 更新收藏记录
 * @param {string} articleId
 * @returns
 */
export function updateCollection(articleId) {
    return request.post(`/interaction/foot/collection`, null, { params: { articleId } });
}

/**
 * 更新点赞记录
 * @param {string} articleId
 * @returns
 */
export function updatePraise(articleId) {
    return request.post(`/interaction/foot/praise`, null, { params: { articleId } });
}

/**
 * 记录浏览
 * @param {string|number} articleId
 * @returns
 */
export function recordArticleBrowse(articleId) {
    return request.post('/interaction/foot/browse-with-count', null, { params: { articleId } });
}

/**
 * 添加评论
 * @param {object} params 评论参数
 * @param {number} params.articleId 文章id
 * @param {number} params.parentId 父评论id
 * @param {string} params.content 评论内容
 * @returns
 */
export function saveReview(params) {
    return request.post(`/interaction/review/save`, params);
}

export function retryReading(commentId) {
    return request.post(`/interaction/review/${commentId}/reading/retry`);
}

/**
 * 获取互动通知（点赞/收藏/评论/浏览量
 * @returns {Promise<NotificationVO[]>}
 */
export function getNotifications() {
    return request.get(`/interaction/foot/getNotifications`);
}

/**
 * 查询文章评论
 * @param {string} articleId
 * @returns
 */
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
