import { API_CONFIG } from '@/config'
import request from '@/utils/http.js'

export function login(params) {
    return request.post('/user/account/login/password', {
        username: params.username,
        email: params.email,
        password: params.password
    });
}

export function loginByEmailCode(params) {
    return request.post('/user/account/login/captcha', {
        email: params.email,
        captcha: params.captcha
    });
}

export function signUp(params) {
    return request.post('/user/account/register', {
        email: params.email,
        username: params.username,
        password: params.password,
        captcha: params.captcha
    });
}

export function captcha(email) {
    return request.get('/user/account/captcha', { params: { email } });
}

export function getUserBySelf() {
    return request.get('/user/bySelf');
}

export function getUserById(id) {
    return request.get('/user/byId', { params: { id } });
}

export function getPublicProfile(userId) {
    return request.get(`/user/profile/${userId}`);
}

export function searchUsers(keyword, page) {
    return request.get('/user/search', { params: { keyword, page } });
}

export function getFollowNotifications() {
    return request.get('/user/follow/notifications');
}

export function getFollowCounts() {
    return request.get('/user/follow/counts');
}

export function getFollowPage(fans, query, before) {
    return request.get('/user/follow/list', { params: { fans, query, before } });
}

export function updateUser(data) {
    return request.post('/user/update', data);
}

export function uploadAvatar(file) {
    const formData = new FormData();
    formData.append('file', file);
    return request.post('/user/file/avatar/upload', formData, {
        headers: {
            'Content-Type': 'multipart/form-data'
        }
    });
}

export async function getOAuthProviders() {
    const response = await fetch(`${API_CONFIG.baseURL.replace(/\/$/, '')}/api/user/account/oauth2/providers`, {
        credentials: 'omit'
    });
    if (!response.ok) return [];
    const result = await response.json();
    return Array.isArray(result.data) ? result.data : [];
}

export function oauthLogin(provider) {
    window.location.href = `${API_CONFIG.baseURL.replace(/\/$/, '')}/api/user/oauth2/authorization/${provider}`;
}

/**
 * 获取好友列表（详细）
 * @returns
 */
export function getFriendList() {
    return request.get(`/user/friends/detailed`);
}

/**
 * 关注用户
 * @param {string|number} userId
 * @returns
 */
export function followUser(userId) {
    return request.post(`/user/follow/${userId}`);
}

/**
 * 取消关注
 * @param {string|number} userId
 * @returns
 */
export function unfollowUser(userId) {
    return request.delete(`/user/follow/${userId}`);
}

/**
 * 查询与目标用户的关注关系
 * @param {string|number} userId
 * @returns
 */
export function getFriendRelation(userId) {
    return request.get(`/user/relation/${userId}`);
}
