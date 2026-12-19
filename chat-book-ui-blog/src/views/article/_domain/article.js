import request from '@/utils/http.js'

export function getArticleNotInterestedPage(pageNo, pageSize) {
    return request.get('/article/recommendation-feedback/not-interested', { params: { pageNo, pageSize } });
}

export function setArticleNotInterested(articleId, notInterested) {
    const path = `/article/recommendation-feedback/not-interested/${articleId}`;
    return notInterested ? request.put(path) : request.delete(path);
}

/**
 * 上传文件
 * @param {string} file
 * @returns
 */
export function uploadFile(file) {
    // 创建 FormData 对象
    const formData = new FormData();
    // 将文件添加到 FormData ?
    formData.append('file', file);
    // 配置请求?
    const config = {
        headers: {
            'Content-Type': 'multipart/form-data' // 重要：让浏览器自动设?multipart/form-data 的边?
        }
    };
    return request.post(`/article/file/upload`, formData, config);
}

/**
 * 查询文章
 * @param {string} id
 * @returns
 */
export function queryArticle(id) {
    return request.get(`/article/query`, { params: { id } });
}

/**
 * 保存草稿
 * @param {object} params ArticleVO
 * @returns
 */
export function saveDraftArticle(params) {
    return request.post(`/article/saveDraft`, params);
}

export async function renameArticle({ articleId, originalTitle, title, currentVersionNo }) {
    const result = await request.post('/article/rename', {
        articleId, originalTitle: originalTitle ?? '', title,
        ...(currentVersionNo != null ? { currentVersionNo } : {})
    });
    if (result?.articleId !== articleId || !Number.isInteger(result.currentVersionNo) || result.currentVersionNo < 1) {
        throw new Error('未收到文章的新版本，请刷新后确认标题');
    }
    return result;
}

/**
 * 发布文章
 * @param {object} params ArticleVO
 * @returns
 */
export function publishArticle(params) {
    return request.post(`/article/publish`, params);
}

/**
 * 兼容旧接口：统一映射到草稿保?
 * @param {object} params ArticleVO
 * @returns
 */
export function addArticle(params) {
    return saveDraftArticle(params);
}

/**
 * 兼容旧接口：统一映射到草稿保?
 * @param {object} params ArticleVO
 * @returns
 */
export function updateArticle(params) {
    return saveDraftArticle(params);
}

/**
 * 删除文章
 * @param {string} id
 * @returns
 */
export function deleteArticle(id) {
    return request.delete(`/article/delete`, { params: { id } });
}

export function deleteArticleDraft(id) {
    return request.delete('/article/draft', { params: { id } });
}

export function unpublishArticle(id) {
    return request.post('/article/unpublish', null, { params: { id } });
}

export function republishArticle(id) {
    return request.post('/article/republish', null, { params: { id } });
}

export function getManagedArticlePage(pageNo, pageSize, status) {
    return request.post('/article/managedArticlePage', { pageNo, pageSize }, { params: { status } });
}

/**
 * 获取最新文章列?
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getLatestArticles(pageNo, pageSize) {
    return request.post('/article/latest', { pageNo, pageSize });
}

/**
 * 获取热门文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getHotPage(pageNo, pageSize) {
    return request.post('/article/hotPage', { pageNo, pageSize });
}

/**
 * 获取今日热门文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getTodayHotPage(pageNo, pageSize) {
    return request.post('/article/todayHotPage', { pageNo, pageSize });
}

/**
 * 根据分类获取文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} category
 */
export function getCategoryPage(pageNo, pageSize, category) {
    return request.post('/article/categoryPage', { pageNo, pageSize, category });
}

export function getFilteredArticles(params) {
    return request.post('/article/multiFilterPage', params);
}

/**
 * 根据关键词搜索文?
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} keyword
 */
export function getLikePage(pageNo, pageSize, keyword) {
    return request.post('/article/likePage', { pageNo, pageSize, keyword });
}

/**
 * 获取系统推荐文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getSystemRecommendPage(pageNo, pageSize) {
    return request.post('/article/systemRecommendPage', { pageNo, pageSize });
}

/**
 * 获取个性化推荐文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getPersonalRecommendPage(pageNo, pageSize) {
    return request.post('/article/personalRecommendPage', { pageNo, pageSize });
}

/**
 * 获取用户历史阅读文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} userId
 */
export function getUserHistoryPage(pageNo, pageSize) {
    return request.post('/article/userHistoryPage', { pageNo, pageSize });
}

/**
 * 获取用户收藏文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} userId
 */
export function getUserCollectPage(pageNo, pageSize) {
    return request.post('/article/userCollectPage', { pageNo, pageSize });
}

/**
 * 获取用户发布的文章列?
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} userId
 */
export function getUserArticlePage(pageNo, pageSize) {
    return request.post('/article/userArticlePage', { pageNo, pageSize });
}

export function getAuthorArticlePage(userId, pageNo, pageSize) {
    return request.get('/article/authorArticlePage', { params: { userId, pageNo, pageSize } });
}

export function getCreatorDashboard() {
    return request.get('/article/creator/dashboard');
}

export function getAuthorActivity(userId) {
    return request.get('/article/creator/activity', { params: { userId } });
}

export function getArticleModerationNotices() {
    return request.get('/article/moderation-notices');
}

export function requestArticleModerationReview(articleId, moderationId, reason) {
    return request.post('/article/moderation-reviews', { articleId, moderationId, reason });
}

export function getModerationRevisionBase(articleId, moderationId) {
    return request.get(`/article/${articleId}/moderation-revisions/${moderationId}`);
}

export function submitModerationRevision(articleId, moderationId, revision) {
    return request.post(`/article/${articleId}/moderation-revisions/${moderationId}`, revision);
}

/**
 * 获取用户草稿箱文章列?
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} userId
 */
export function getUserDraftArticlePage(pageNo, pageSize) {
    return request.post('/article/userDraftArticlePage', { pageNo, pageSize });
}

/**
 * 获取管理员审核文章列?
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getAdminArticlePage(pageNo, pageSize) {
    return request.post('/article/adminArticlePage', { pageNo, pageSize });
}

/**
 * 根据内容类型获取文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {number} contentType
 */
export function getContentTypePage(pageNo, pageSize, contentType) {
    return request.post('/article/contentTypePage', { pageNo, pageSize, contentType });
}

/**
 * 根据标签获取文章列表
 * @param {number} pageNo
 * @param {number} pageSize
 * @param {string} authorTagName
 */
export function getTagPage(pageNo, pageSize, authorTagName) {
    return request.post('/article/tagPage', { pageNo, pageSize, authorTagName });
}

/**
 * 获取相关推荐文章列表
 * @param {number} articleId
 * @param {number} pageNo
 * @param {number} pageSize
 */
export function getRelatedPage(articleId, pageNo, pageSize) {
    return request.post('/article/relatedPage', { articleId, pageNo, pageSize });
}
