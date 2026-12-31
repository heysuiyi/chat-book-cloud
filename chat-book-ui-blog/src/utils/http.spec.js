// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import NProgress from 'nprogress';
import router from '@/router/index.js';
import request from './http.js';
import { clearTokens, setTokens, refreshAccessToken, logoutAndRevoke } from './token.js';

vi.mock('nprogress', () => ({ default: { configure: vi.fn(), start: vi.fn(), done: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: Object.assign(vi.fn(), { error: vi.fn() }) }));

beforeEach(async () => {
    vi.stubGlobal('scrollTo', vi.fn());
    localStorage.setItem('token', 'signed-in');
    await router.push('/creative/agent');
});

afterEach(() => {
    vi.clearAllMocks();
    vi.unstubAllGlobals();
    localStorage.clear();
});

const respond = async config => ({ config, request: {}, data: { code: 200, data: [] } });

it('leaves loading feedback to the AI conversation for both initial and follow-up requests', async () => {
    await request.get('/agent/models/providers', { adapter: respond });
    await request.get('/agent/models', { adapter: respond });
    await router.push('/creative/agent/42');
    await request.get('/agent/session/detail', { adapter: respond });

    expect(NProgress.start).not.toHaveBeenCalled();
    expect(NProgress.done).not.toHaveBeenCalled();
});

it('keeps progress tied to the page that started each request across navigation', async () => {
    await expect(request.get('/agent/session/page', {
        adapter: async config => {
            await router.push('/');
            throw Object.assign(new Error('Network Error'), { config });
        }
    })).rejects.toThrow('Network Error');
    expect(NProgress.done).not.toHaveBeenCalled();

    await request.get('/article/page', {
        adapter: async config => {
            await router.push('/creative/agent');
            return respond(config);
        }
    });
    expect(NProgress.start).toHaveBeenCalledOnce();
    expect(NProgress.done).toHaveBeenCalledOnce();
});

it('settles superseded requests and keeps the latest duplicate tracked until it finishes', async () => {
    await router.push('/');
    const releases = [];
    const send = () => request.post('/article/test', { id: 1 }, {
        adapter: config => new Promise(resolve => releases.push(() => resolve(respond(config))))
    }).catch(error => error.code);
    const first = send();
    await vi.waitFor(() => expect(releases).toHaveLength(1));
    const second = send();
    await vi.waitFor(() => expect(releases).toHaveLength(2));
    releases[0]();
    await expect(first).resolves.toBe('ERR_CANCELED');
    expect(NProgress.done).not.toHaveBeenCalled();

    const last = send();
    await vi.waitFor(() => expect(releases).toHaveLength(3));
    releases[1]();
    releases[2]();
    await expect(second).resolves.toBe('ERR_CANCELED');
    await expect(last).resolves.toEqual([]);
    expect(NProgress.done).toHaveBeenCalledOnce();
});

it('keeps parallel file uploads independent and honors caller cancellation', async () => {
    const upload = name => {
        const body = new FormData();
        body.append('file', new File(['content'], name));
        return request.post('/article/file/upload', body, { adapter: respond });
    };
    await expect(Promise.all([upload('a.png'), upload('b.png')])).resolves.toEqual([[], []]);
    const controller = new AbortController();
    controller.abort();
    await expect(request.post('/article/test', {}, { signal: controller.signal, adapter: respond }))
        .rejects.toMatchObject({ code: 'ERR_CANCELED' });
});

const tokens = { accessToken: 'renewed', refreshToken: 'next' };
const refreshed = { json: async () => ({ code: 200, data: tokens }) };

it.each([false, 0, null, ''])('preserves a successful retry value of %j', async data => {
    localStorage.setItem('refreshToken', 'original');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(refreshed));
    const adapter = async config => ({
        config, request: {}, data: config.headers.token === 'renewed' ? { code: 200, data } : { code: 401 }
    });
    await expect(request.post('/toggle', {}, { adapter })).resolves.toBe(data);
    expect(localStorage.getItem('token')).toBe('renewed');
});

it('shares refresh across HTTP and business 401s and retries each request only once', async () => {
    localStorage.setItem('refreshToken', 'original');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(refreshed));
    const adapter = async config => {
        if (config.headers.token === 'renewed') return respond(config);
        if (config.url === '/http') throw Object.assign(new Error('401'), { config, response: { status: 401 } });
        return { config, request: {}, data: { code: 401 } };
    };
    await expect(Promise.all([request.get('/http', { adapter }), request.get('/api', { adapter })]))
        .resolves.toEqual([[], []]);
    expect(fetch).toHaveBeenCalledOnce();
});

it('expires the session after one failed retry and preserves the return route', async () => {
    localStorage.setItem('refreshToken', 'original');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(refreshed));
    const adapter = vi.fn(async config => ({ config, request: {}, data: { code: 401 } }));
    await expect(request.get('/expired', { adapter })).rejects.toThrow('Unauthorized');
    expect(adapter).toHaveBeenCalledTimes(2);
    expect(fetch).toHaveBeenCalledOnce();
    expect(localStorage.getItem('token')).toBeNull();
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('Login'));
    expect(router.currentRoute.value.query.next).toBe('/creative/agent');
});

it('does not revive a signed-out account or replace a newer login after a delayed refresh', async () => {
    localStorage.setItem('refreshToken', 'original');
    const deferred = Promise.withResolvers();
    vi.stubGlobal('fetch', vi.fn().mockReturnValue(deferred.promise));
    const refreshing = refreshAccessToken();
    clearTokens();
    setTokens({ accessToken: 'other', refreshToken: 'unrelated' });
    deferred.resolve(refreshed);
    await expect(refreshing).resolves.toBeNull();
    expect(localStorage.getItem('token')).toBe('other');
});

it('ignores a stale unauthorized response from a previous login', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(refreshed));
    const adapter = async config => {
        setTokens({ accessToken: 'other', refreshToken: 'unrelated' });
        return { config, request: {}, data: { code: 401 } };
    };
    await expect(request.post('/old-session', {}, { adapter })).rejects.toThrow();
    expect(fetch).not.toHaveBeenCalled();
    expect(localStorage.getItem('token')).toBe('other');
});

it('clears the old session immediately and leaves a subsequent login intact during revocation', async () => {
    localStorage.setItem('refreshToken', 'original');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({}));
    const loggingOut = logoutAndRevoke();
    expect(localStorage.getItem('token')).toBeNull();
    setTokens(tokens);
    await loggingOut;
    expect(localStorage.getItem('token')).toBe('renewed');
});
