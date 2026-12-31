// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest';
import { hasDraft, isDraftNewer, loadDraft, saveDraft } from './draftStorage.js';

afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
    localStorage.clear();
});

it.each([
    { content: '<p><img src="sample.png"></p>' },
    { content: '<video src="clip.mp4"></video>' },
    { content: '<audio src="clip.mp3"></audio>' },
    { abstractText: '只有摘要' }
])('preserves a draft that the editor considers meaningful %o', data => {
    expect(saveDraft(7, null, data)).toBe(true);
    expect(loadDraft(7, null)).toMatchObject(data);
    expect(hasDraft(7, null)).toBe(true);
    expect(loadDraft(8, null)).toBeNull();
    expect(loadDraft(7, 99)).toBeNull();
});

it('ignores placeholder markup and expires the exact draft after seven days', () => {
    vi.useFakeTimers();
    expect(saveDraft(7, null, { content: '<p>&nbsp;</p>' })).toBe(false);
    expect(saveDraft(7, 42, { title: '作品', currentVersionNo: 2 })).toBe(true);
    const draft = loadDraft(7, 42);
    expect(draft.currentVersionNo).toBe(2);
    expect(isDraftNewer(draft, draft.savedAt)).toBe(false);
    vi.advanceTimersByTime(7 * 86400000);
    expect(loadDraft(7, 42)).toBeNull();
    expect(localStorage.getItem('draft:7:42')).toBeNull();
});

it('preserves an earlier draft if the next write fails', () => {
    const draft = { title: '旧版' };
    saveDraft(7, 42, draft);
    vi.spyOn(console, 'error').mockImplementation(() => {});
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('quota'); });
    expect(saveDraft(7, 42, { title: '新版' })).toBe(false);
    expect(loadDraft(7, 42)).toMatchObject(draft);
});
