import DOMPurify from "dompurify";
import MarkdownIt from "markdown-it";
import type { ReviewArticleContent } from "@/types/admin";

const markdown = new MarkdownIt({ html: true, linkify: true });

export function renderReviewContent({ content, contentFormat }: ReviewArticleContent) {
  if (!content?.trim()) return "";
  return DOMPurify.sanitize(contentFormat === "MARKDOWN" ? markdown.render(content) : content, {
    ALLOWED_TAGS: [
      "a", "audio", "blockquote", "br", "caption", "code", "del", "div", "em", "figcaption", "figure",
      "h1", "h2", "h3", "h4", "h5", "h6", "hr", "img", "li", "mark", "ol", "p", "pre", "s",
      "source", "span", "strong", "sub", "sup", "table", "tbody", "td", "tfoot", "th", "thead", "tr",
      "u", "ul", "video",
    ],
    ALLOWED_ATTR: ["alt", "colspan", "controls", "href", "rowspan", "src", "start", "title", "type"],
    ALLOW_ARIA_ATTR: false,
    ALLOW_DATA_ATTR: false,
  }).trim();
}
