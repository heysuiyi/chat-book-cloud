import { API_CONFIG } from '@/config/index.js';

const ACCESS_TOKEN_KEY = 'token';
const REFRESH_TOKEN_KEY = 'refreshToken';
let revision = 0;
let observedToken;
let refreshing;

export const getAccessToken = () => localStorage.getItem(ACCESS_TOKEN_KEY);
export const getRefreshToken = () => localStorage.getItem(REFRESH_TOKEN_KEY);

// 切换账号和退出会使旧请求失效，同一会话正常续期不改变版本。
export function sessionRevision() {
    const token = getAccessToken();
    if (token !== observedToken) {
        observedToken = token;
        revision++;
    }
    return revision;
}

function storeTokens(tokens) {
    const access = typeof tokens?.accessToken === 'string' && tokens.accessToken.trim();
    const refresh = typeof tokens?.refreshToken === 'string' && tokens.refreshToken.trim();
    if (!access || !refresh) throw new Error('登录接口未返回有效的双 Token');

    localStorage.setItem(ACCESS_TOKEN_KEY, access);
    localStorage.setItem(REFRESH_TOKEN_KEY, refresh);
    observedToken = access;
    return access;
}

export function setTokens(tokens) {
    storeTokens(tokens);
    revision++;
}

export function clearTokens() {
    localStorage.removeItem(ACCESS_TOKEN_KEY);
    localStorage.removeItem(REFRESH_TOKEN_KEY);
    localStorage.removeItem('avatar');
    observedToken = null;
    revision++;
}

function postToken(action, refreshToken) {
    const base = (API_CONFIG.baseURL || '').replace(/\/$/, '');
    return fetch(`${base}/api/user/account/${action}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken })
    });
}

async function renew(session, token) {
    try {
        const response = await postToken('refresh', token);
        const result = await response.json();
        if (session !== sessionRevision() || token !== getRefreshToken()) return null;
        return result.code === 200 ? storeTokens(result.data) : null;
    } catch (error) {
        console.error('Token refresh failed:', error);
        return null;
    } finally {
        if (refreshing?.session === session) refreshing = null;
    }
}

export async function refreshAccessToken() {
    const token = getRefreshToken();
    if (!token) return null;
    const session = sessionRevision();
    if (refreshing?.session !== session) {
        refreshing = { session, result: renew(session, token) };
    }
    return refreshing.result;
}

export async function logoutAndRevoke() {
    const refreshToken = getRefreshToken();
    clearTokens();
    if (!refreshToken) return;
    try {
        await postToken('logout', refreshToken);
    } catch (error) {
        console.warn('Logout revoke failed:', error);
    }
}
