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
