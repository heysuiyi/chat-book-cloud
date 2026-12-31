export function hasMeaningfulContent(articleId, title, html, summary) {
    return Boolean(articleId || title?.trim() || summary?.trim()
        || /<(img|audio|video)\b/i.test(html) || extractTextSummarySource(html));
}

export function extractTextSummarySource(html) {
    if (!html) {
        return '';
    }
    return html
        .replace(/<style[\s\S]*?<\/style>/gi, ' ')
        .replace(/<script[\s\S]*?<\/script>/gi, ' ')
        .replace(/<[^>]+>/g, ' ')
        .replace(/&nbsp;/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
        .slice(0, 12000);
}
