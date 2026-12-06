import { API_CONFIG } from '@/config/index.js';

export function reportRecommendationEvent(recommendationId, articleId, event, surface = 'home') {
    const body = new URLSearchParams({ recommendationId, articleId, event });
    const endpoint = surface === 'related' ? 'relatedRecommendationEvent' : 'homeRecommendationEvent';
    void fetch(`${API_CONFIG.baseURL}/api/article/${endpoint}`, {
        method: 'POST',
        credentials: 'omit',
        keepalive: true,
        body
    }).catch(() => {});
}
