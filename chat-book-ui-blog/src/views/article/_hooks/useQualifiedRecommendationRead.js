import { watch } from 'vue';
import { reportRecommendationEvent } from '../_domain/homeRecommendation.js';

const REQUIRED_PROGRESS = 50;
const REQUIRED_VISIBLE_MS = 10_000;

export function useQualifiedRecommendationRead({ articleId, content, readingProgress, getRecommendationId }) {
    watch([articleId, content], ([id, body], _, onCleanup) => {
        const batchId = getRecommendationId();
        if (!id || !body || !batchId || typeof IntersectionObserver === 'undefined') return;

        let bodyVisible = false;
        let visibleSince = null;
        let visibleMilliseconds = 0;
        let stopped = false;

        function foregroundTime() {
            return visibleMilliseconds + (visibleSince === null ? 0 : performance.now() - visibleSince);
        }

        function reportIfQualified() {
            if (stopped || !bodyVisible || document.hidden || readingProgress.value < REQUIRED_PROGRESS
                || foregroundTime() < REQUIRED_VISIBLE_MS) return;

            stopTracking();
            reportRecommendationEvent(batchId, id, 'QUALIFIED_READ');
        }

        function updateForegroundTiming() {
            if (bodyVisible && !document.hidden) {
                visibleSince ??= performance.now();
            } else {
                visibleMilliseconds = foregroundTime();
                visibleSince = null;
            }
        }

        const observer = new IntersectionObserver(([entry]) => {
            bodyVisible = entry.isIntersecting;
            updateForegroundTiming();
            reportIfQualified();
        });
        observer.observe(body);
        document.addEventListener('visibilitychange', updateForegroundTiming);
        const progressWatch = watch(readingProgress, reportIfQualified);
        const timer = setInterval(reportIfQualified, 1000);

        function stopTracking() {
            if (stopped) return;
            stopped = true;
            observer.disconnect();
            document.removeEventListener('visibilitychange', updateForegroundTiming);
            progressWatch();
            clearInterval(timer);
        }

        onCleanup(stopTracking);
    }, { flush: 'post', immediate: true });
}
