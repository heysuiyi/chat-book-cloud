import { watch } from 'vue';
import { API_CONFIG } from '@/config/index.js';

const MIN_VISIBLE_RATIO = 0.5;
const MIN_VISIBLE_TIME_MS = 1000;

function reportRecommendationEvent(recommendationId, articleId, event) {
    const body = new URLSearchParams({ recommendationId, articleId, event });
    void fetch(`${API_CONFIG.baseURL}/api/article/homeRecommendationEvent`, {
        method: 'POST',
        credentials: 'omit',
        keepalive: true,
        body
    }).catch(() => {});
}

export function useHomeRecommendationTracking(articleList, recommendationId) {
    watch([articleList, recommendationId], ([list, batchId], _, onCleanup) => {
        if (!list || !batchId || typeof IntersectionObserver === 'undefined') return;

        const pendingCards = new Set(list.querySelectorAll('[data-recommended-article-id]'));
        const timers = new Map();

        function cancelImpression(card) {
            clearTimeout(timers.get(card));
            timers.delete(card);
        }

        function updateIntersections(entries) {
            if (document.hidden) return;

            for (const { target, isIntersecting, intersectionRatio } of entries) {
                if (!pendingCards.has(target)) continue;
                if (!isIntersecting || intersectionRatio < MIN_VISIBLE_RATIO) {
                    cancelImpression(target);
                } else if (!timers.has(target)) {
                    const timer = setTimeout(() => {
                        updateIntersections(observer.takeRecords());
                        if (document.hidden || timers.get(target) !== timer) return;

                        cancelImpression(target);
                        pendingCards.delete(target);
                        observer.unobserve(target);
                        reportRecommendationEvent(batchId, target.dataset.recommendedArticleId, 'IMPRESSION');
                    }, MIN_VISIBLE_TIME_MS);
                    timers.set(target, timer);
                }
            }
        }

        const observer = new IntersectionObserver(updateIntersections, { threshold: MIN_VISIBLE_RATIO });
        pendingCards.forEach(card => observer.observe(card));

        function stopObserving() {
            timers.forEach(timer => clearTimeout(timer));
            timers.clear();
            observer.takeRecords();
            observer.disconnect();
        }

        function resetVisibilityTiming() {
            stopObserving();
            if (!document.hidden) pendingCards.forEach(card => observer.observe(card));
        }

        document.addEventListener('visibilitychange', resetVisibilityTiming);
        onCleanup(() => {
            stopObserving();
            pendingCards.clear();
            document.removeEventListener('visibilitychange', resetVisibilityTiming);
        });
    }, { flush: 'post' });

    function recordRecommendationClick(articleId) {
        if (recommendationId.value) {
            reportRecommendationEvent(recommendationId.value, articleId, 'CLICK');
        }
    }

    return { recordRecommendationClick };
}
