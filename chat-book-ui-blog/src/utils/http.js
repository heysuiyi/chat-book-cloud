import axios from 'axios';
import router from "@/router/index.js";
import { loginLocation } from '@/router/login-return.js';
import { notify } from '@/utils/feedback.js';
import { API_CONFIG } from "@/config/index.js";
import { HTTP_STATUS } from "@/constants/index.js";
import NProgress from 'nprogress';
import 'nprogress/nprogress.css';
import { getAccessToken, refreshAccessToken, clearTokens } from '@/utils/token.js';

/**
 * NProgress 配置
 */
NProgress.configure({
    showSpinner: false,
    speed: 500,
    minimum: 0.3
});

const pending = new Map();
let activeProgress = 0;

function trackRequest(config) {
    // Axios 会在派发时转换请求体。保存原始键，旧请求结束时只能移除自己的登记。
    const { method, url, params, data } = config;
    const upload = typeof FormData !== 'undefined' && data instanceof FormData;
    if (upload) {
        config.headers.delete('Content-Type');
    } else if (!config.signal && !['get', 'head', 'options'].includes(method)) {
        const key = JSON.stringify([method, url, params, data]);
        pending.get(key)?.abort();
        const controller = new AbortController();
        pending.set(key, controller);
        config.signal = controller.signal;
        config._pendingKey = key;
    }

    config._showProgress = router.currentRoute.value.meta.showProgress !== false;
    if (config._showProgress && ++activeProgress === 1) NProgress.start();
}

function finishRequest(config) {
    if (config?._showProgress && --activeProgress === 0) NProgress.done();
    const key = config?._pendingKey;
    if (key && pending.get(key)?.signal === config.signal) pending.delete(key);
}

const service = axios.create({
    baseURL: API_CONFIG.baseURL + '/api',
    timeout: API_CONFIG.timeout || 10000,
    headers: {
        'Content-Type': 'application/json',
    },
    withCredentials: true
});

service.interceptors.request.use(config => {
    const token = getAccessToken();
    if (token) {
        config.headers.Authorization = `Bearer ${token}`;
        config.headers.token = token;
    }
    trackRequest(config);
    return config;
});

/**
 * 统一错误提示处理
 */
function handleError(code, msg) {
    let displayMsg = msg || '系统操作异常';
    if (msg?.includes('timeout')) displayMsg = '请求超时，请稍后重试';
    if (msg?.includes('Network Error')) displayMsg = '网络连接异常';

    if (code === HTTP_STATUS.UNAUTHORIZED || code === 401) {
        if (!window.isUnauthorizedNotifying) {
            window.isUnauthorizedNotifying = true;
            notify.error({
                title: '登录失效',
                message: '正在尝试刷新登录状态...',
                duration: 2000,
                onClose: () => { window.isUnauthorizedNotifying = false; }
            });
        }
        return;
    }

    notify({
        message: displayMsg,
        type: 'error',
        duration: 3 * 1000
    });
}

function isUnauthorized(code) {
    return code === HTTP_STATUS.UNAUTHORIZED || code === 401;
}

function isRefreshRequest(config) {
    const url = String(config?.url || '');
    return url.includes('/user/account/refresh');
}

function redirectToLogin() {
    clearTokens();
    openLogin();
}

function openLogin() {
    const currentRoute = router.currentRoute.value;
    if (currentRoute.name !== 'Login') router.push(loginLocation(currentRoute));
}

async function tryRefreshAndRetry(originalRequest) {
    if (!originalRequest || originalRequest._retry || isRefreshRequest(originalRequest)) {
        return null;
    }

    originalRequest._retry = true;
    const newToken = await refreshAccessToken();
    if (!newToken) {
        return null;
    }

    return service(originalRequest);
}

/**
 * 响应拦截器
 */
service.interceptors.response.use(
    async (response) => {
        finishRequest(response.config);

        const res = response.data;

        if (response.request.responseType === 'blob' || response.request.responseType === 'arraybuffer') {
            return res;
        }

        if (res.code === 200 || res.code === 0 || !res.code) {
            return res.data !== undefined ? res.data : res;
        }

        if (isUnauthorized(res.code)) {
            handleError(res.code, res.msg);
            const retryResponse = await tryRefreshAndRetry(response.config);
            if (retryResponse) {
                return retryResponse;
            }
            redirectToLogin();
            return Promise.reject(new Error(res.msg || 'Unauthorized'));
        }

        handleError(res.code, res.msg);
        return Promise.reject(new Error(res.msg || 'Error'));
    },
    async (error) => {
        finishRequest(error.config);
        if (axios.isCancel(error)) throw error;

        const { response, message } = error;
        const status = response ? response.status : null;
        const errorMsg = response?.data?.msg || message;
        const originalRequest = error.config;

        // HTTP 401: 尝试自动刷新 Token
        if (isUnauthorized(status)) {
            handleError(status, errorMsg);
            const retryResponse = await tryRefreshAndRetry(originalRequest);
            if (retryResponse) {
                return retryResponse;
            }
            redirectToLogin();
            return Promise.reject(error);
        }

        handleError(status, errorMsg);
        return Promise.reject(error);
    }
);

/**
 * 检查是否登录
 * @returns {boolean} true: 已登录 false: 未登录
 */
export function checkLogin() {
    const token = getAccessToken();
    if (!token) {
        notify.warning('请先登录');
        openLogin();
        return false;
    }
    return true;
}

export default service;
