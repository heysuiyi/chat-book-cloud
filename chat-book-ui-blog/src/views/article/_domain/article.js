import request from '@/utils/http.js';
import { upload } from '@/utils/upload.js';

export function getArticleNotInterestedPage(pageNo, pageSize) {
    return request.get('/article/recommendation-feedback/not-interested', { params: { pageNo, pageSize } });
}

export function setArticleNotInterested(articleId, notInterested) {
    const path = `/article/recommendation-feedback/not-interested/${articleId}`;
    return notInterested ? request.put(path) : request.delete(path);
}

export function uploadFile(file) {
    return upload('/article/file/upload', file);
}

export function queryArticle(id) {
    return request.get('/article/query', { params: { id } });
}

export function saveDraftArticle(params) {
    return request.post('/article/saveDraft', params);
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

export function publishArticle(params) {
    return request.post('/article/publish', params);
}

// 旧版新增、更新接口均保存为草稿。
export { saveDraftArticle as addArticle, saveDraftArticle as updateArticle };

export function deleteArticle(id) {
    return request.delete('/article/delete', { params: { id } });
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

function articlePage(path) {
    return (pageNo, pageSize) => request.post(path, { pageNo, pageSize });
}

export const getLatestArticles = articlePage('/article/latest');
export const getHotPage = articlePage('/article/hotPage');
export const getTodayHotPage = articlePage('/article/todayHotPage');
export const getSystemRecommendPage = articlePage('/article/systemRecommendPage');
export const getPersonalRecommendPage = articlePage('/article/personalRecommendPage');
export const getUserHistoryPage = articlePage('/article/userHistoryPage');
export const getUserCollectPage = articlePage('/article/userCollectPage');
export const getUserArticlePage = articlePage('/article/userArticlePage');
export const getUserDraftArticlePage = articlePage('/article/userDraftArticlePage');
export const getAdminArticlePage = articlePage('/article/adminArticlePage');

export function getCategoryPage(pageNo, pageSize, category) {
    return request.post('/article/categoryPage', { pageNo, pageSize, category });
}

export function getFilteredArticles(params) {
    return request.post('/article/multiFilterPage', params);
}

export function getLikePage(pageNo, pageSize, keyword) {
    return request.post('/article/likePage', { pageNo, pageSize, keyword });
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

export function getContentTypePage(pageNo, pageSize, contentType) {
    return request.post('/article/contentTypePage', { pageNo, pageSize, contentType });
}

export function getTagPage(pageNo, pageSize, authorTagName) {
    return request.post('/article/tagPage', { pageNo, pageSize, authorTagName });
}

export function getRelatedPage(articleId, pageNo, pageSize) {
    return request.post('/article/relatedPage', { articleId, pageNo, pageSize });
}
