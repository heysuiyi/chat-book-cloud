// @vitest-environment jsdom

import { effectScope, nextTick, ref } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import { reportRecommendationEvent } from '../_domain/homeRecommendation.js';
import { useQualifiedRecommendationRead } from './useQualifiedRecommendationRead.js';

vi.mock('../_domain/homeRecommendation.js', () => ({ reportRecommendationEvent: vi.fn() }));

let scope;
afterEach(() => {
    scope?.stop();
    vi.clearAllMocks();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.useRealTimers();
});

it.each(['home', 'related'])('attributes one %s read after foreground viewing and sufficient progress', async surface => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'performance'] });
    let onIntersection;
    let hidden = false;
    vi.spyOn(document, 'hidden', 'get').mockImplementation(() => hidden);
    vi.stubGlobal('IntersectionObserver', class {
        constructor(callback) { onIntersection = callback; }
        observe() {}
        disconnect() {}
    });
    const articleId = ref('42');
    const content = ref(null);
    const readingProgress = ref(0);
    let recommendation = { batchId: 'batch-a', surface };
    scope = effectScope();
    scope.run(() => useQualifiedRecommendationRead({
        articleId, content, readingProgress, getRecommendation: () => recommendation
    }));

    vi.advanceTimersByTime(15_000);
    expect(reportRecommendationEvent).not.toHaveBeenCalled();
    content.value = document.createElement('article');
    await nextTick();
    onIntersection([{ isIntersecting: true }]);
    vi.advanceTimersByTime(4000);

    hidden = true;
    document.dispatchEvent(new Event('visibilitychange'));
    vi.advanceTimersByTime(15_000);
    readingProgress.value = 50;
    await nextTick();
    expect(reportRecommendationEvent).not.toHaveBeenCalled();

    hidden = false;
    document.dispatchEvent(new Event('visibilitychange'));
    onIntersection([{ isIntersecting: false }]);
    vi.advanceTimersByTime(10_000);
    expect(reportRecommendationEvent).not.toHaveBeenCalled();

    onIntersection([{ isIntersecting: true }]);
    readingProgress.value = 49;
    await nextTick();
    vi.advanceTimersByTime(6000);
    expect(reportRecommendationEvent).not.toHaveBeenCalled();
    readingProgress.value = 50;
    await nextTick();
    expect(reportRecommendationEvent).toHaveBeenCalledExactlyOnceWith('batch-a', '42', 'QUALIFIED_READ', surface);

    recommendation = null;
    articleId.value = '43';
    await nextTick();
    vi.advanceTimersByTime(20_000);
    expect(reportRecommendationEvent).toHaveBeenCalledTimes(1);
});
