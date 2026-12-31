import axios from 'axios';
import router from "@/router/index.js";
import { loginLocation } from '@/router/login-return.js';
import { notify } from '@/utils/feedback.js';
import { API_CONFIG } from "@/config/index.js";
import { HTTP_STATUS } from "@/constants/index.js";
import NProgress from 'nprogress';
import 'nprogress/nprogress.css';
import { getAccessToken, refreshAccessToken, clearTokens, sessionRevision } from '@/utils/token.js';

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
    if (config._retry && config._session !== sessionRevision()) throw new axios.CanceledError('会话已切换');
    config._session = sessionRevision();
    const token = getAccessToken();
    if (token) {
        config.headers.Authorization = `Bearer ${token}`;
        config.headers.token = token;
    }
    trackRequest(config);
    return config;
});

function openLogin() {
    const currentRoute = router.currentRoute.value;
    if (currentRoute.name !== 'Login') router.push(loginLocation(currentRoute));
}

let showingRefreshNotice = false;

async function unauthorized(config, error) {
    if (!config || config._session !== sessionRevision()) throw error;
    if (!config._retry && !config.url?.includes('/user/account/refresh')) {
        // 并发请求的 401 可能在本轮续期完成后才返回。
        const current = getAccessToken();
        if (!showingRefreshNotice && current === config.headers.token) {
            showingRefreshNotice = true;
            notify.error({
                title: '登录失效', message: '正在尝试刷新登录状态...', duration: 2000,
                onClose: () => { showingRefreshNotice = false; }
            });
        }
        const renewed = current && current !== config.headers.token ? current : await refreshAccessToken();
        if (config._session !== sessionRevision()) throw error;
        if (renewed) return service({ ...config, _retry: true });
    }
    clearTokens();
    openLogin();
    throw error;
}

function reportError(message) {
    if (message?.includes('timeout')) message = '请求超时，请稍后重试';
    if (message?.includes('Network Error')) message = '网络连接异常';
    notify({ message: message || '系统操作异常', type: 'error', duration: 3000 });
}

service.interceptors.response.use(
    ({ config, request, data }) => {
        finishRequest(config);
        if (['blob', 'arraybuffer'].includes(request?.responseType)) return data;
        if (!data?.code || data.code === HTTP_STATUS.OK) return data?.data !== undefined ? data.data : data;

        if (data.code === HTTP_STATUS.UNAUTHORIZED) {
            return unauthorized(config, new Error(data.msg || 'Unauthorized'));
        }
        reportError(data.msg);
        throw new Error(data.msg || 'Error');
    },
    error => {
        finishRequest(error.config);
        if (axios.isCancel(error)) throw error;
        if (error.response?.status === HTTP_STATUS.UNAUTHORIZED) return unauthorized(error.config, error);
        reportError(error.response?.data?.msg || error.message);
        throw error;
    }
);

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
