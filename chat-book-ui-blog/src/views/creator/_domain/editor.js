import { ARTICLE_TYPE_ENUM } from '@/constants';
export { hasMeaningfulContent, extractTextSummarySource } from '@/utils/articleContent.js';

export function isValidCoverFile(file) {
    return ['image/jpeg', 'image/png'].includes(file.type) && file.size <= 10 * 1024 * 1024;
}

export function readPublishForm(data) {
    return {
        category: data.category ?? null,
        contentType: data.contentType ?? 0,
        abstractText: data.abstractText ?? data.summary ?? '',
        articleType: data.articleType || ARTICLE_TYPE_ENUM.ORIGINAL,
        creationStatements: [...(data.creationStatements || [])],
        cover: data.cover ?? '',
        authorTags: [...(data.authorTags || [])]
    };
}

// Preserve the original Markdown when only the title or publication settings changed.
export function buildArticleBody(html, original) {
    return original && html === original.editorHtml
        ? { content: original.content, contentFormat: original.contentFormat }
        : { content: html, contentFormat: 'HTML' };
}

export function buildArticlePayload({ articleId, currentVersionNo, title, html, original, publishForm, lastSavedAt }) {
    return {
        id: articleId,
        ...(currentVersionNo != null ? { currentVersionNo } : {}),
        title,
        ...buildArticleBody(html, original),
        ...readPublishForm(publishForm),
        updatedAt: lastSavedAt
    };
}
