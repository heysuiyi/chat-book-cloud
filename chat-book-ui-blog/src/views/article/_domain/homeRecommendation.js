import { API_CONFIG } from '@/config/index.js';

export function reportRecommendationEvent(recommendationId, articleId, event) {
    const body = new URLSearchParams({ recommendationId, articleId, event });
    void fetch(`${API_CONFIG.baseURL}/api/article/homeRecommendationEvent`, {
        method: 'POST',
        credentials: 'omit',
        keepalive: true,
        body
    }).catch(() => {});
}
