// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import NProgress from 'nprogress';
import router from '@/router/index.js';
import request from './http.js';

vi.mock('nprogress', () => ({ default: { configure: vi.fn(), start: vi.fn(), done: vi.fn() } }));
vi.mock('@/utils/feedback.js', () => ({ notify: vi.fn() }));

beforeEach(async () => {
    vi.stubGlobal('scrollTo', vi.fn());
    localStorage.setItem('token', 'signed-in');
    await router.push('/creative/agent');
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
