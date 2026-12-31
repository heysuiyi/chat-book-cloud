import createDOMPurify from 'dompurify';
import MarkdownIt from 'markdown-it';
import hljs from 'highlight.js';

const CODE_LANGUAGE_RE = /(?:language|lang)-([\w+-]+)/i;
const CODE_FENCE_LINE_RE = /^\s*```([\w+-]*)?\s*$/;
const ELEMENT_NODE = 1;
const TEXT_NODE = 3;
const TASK_LIST_MARKER_RE = /^\s*\[([ xX])\]\s+/;
const TASK_ITEM_BLOCK_TAGS = new Set([
    'blockquote',
    'div',
    'figure',
    'h1',
    'h2',
    'h3',
    'h4',
    'h5',
    'h6',
    'hr',
    'ol',
    'p',
    'pre',
    'table',
    'ul'
]);
const SAFE_TEXT_ALIGN_VALUES = new Set(['left', 'right', 'center', 'justify', 'start', 'end']);
const SAFE_COLOR_VALUE_RE = /^(#[\da-f]{3,8}|rgba?\([^)]*\)|hsla?\([^)]*\)|var\(--[\w-]+\)|[a-z-]+)$/i;

const markdownParser = new MarkdownIt({
    html: true,
    linkify: true,
    typographer: true
});

const escapeHtml = (value = '') => value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');

export const slugifyHeadingText = (value = '', fallback = 'section') => {
    const normalized = String(value)
        .trim()
        .toLowerCase()
        .replace(/_/g, '-')
        .replace(/[^\w\u3400-\u9fff\s-]/g, '')
        .replace(/\s+/g, '-')
        .replace(/-+/g, '-')
        .replace(/^-|-$/g, '');

    return normalized || fallback;
};

export const createHeadingId = (value = '', occurrenceMap = new Map(), fallback = 'section') => {
    const base = slugifyHeadingText(value, fallback);
    const nextIndex = (occurrenceMap.get(base) || 0) + 1;

    occurrenceMap.set(base, nextIndex);

    return nextIndex === 1 ? base : `${base}-${nextIndex}`;
};

export const parseMarkdownToHtml = (markdown = '') => {
    if (!markdown) {
        return '';
    }

    return markdownParser.render(markdown);
};

const mediaData = /^data:image\/(?:png|gif|jpe?g|webp|bmp|avif);base64,[a-z0-9+/=]+$/i;
const attributes = {
    a: ['href', 'target'],
    audio: ['controls', 'preload', 'src'],
    img: ['alt', 'height', 'src', 'width'],
    input: ['checked', 'disabled', 'type'],
    ol: ['start'],
    source: ['src', 'type'],
    td: ['colspan', 'rowspan'],
    th: ['colspan', 'rowspan', 'scope'],
    video: ['controls', 'height', 'muted', 'playsinline', 'poster', 'preload', 'src', 'width']
};

const sanitizeStyle = (style) => {
    const declarations = [];
    for (const declaration of style.split(';')) {
        const separator = declaration.indexOf(':');
        if (separator === -1) continue;
        const property = declaration.slice(0, separator).trim().toLowerCase();
        const value = declaration.slice(separator + 1).trim();
        if (property === 'text-align' && SAFE_TEXT_ALIGN_VALUES.has(value.toLowerCase())
            || ['color', 'background-color'].includes(property) && SAFE_COLOR_VALUE_RE.test(value)) {
            declarations.push(`${property}: ${value}`);
        }
    }
    return declarations.join('; ');
};

const allowedUrl = (name, value) => {
    if (!value || /^[\\/]{2}/.test(value)) return false;
    if (!/^[a-z][\w+.-]*:/i.test(value) || /^https?:\/\//i.test(value)) return true;
    return name === 'href' ? /^(mailto|tel):/i.test(value) : value.startsWith('blob:') || mediaData.test(value);
};

function createSanitizer() {
    const purifier = createDOMPurify(window);
    purifier.setConfig({
        RETURN_DOM: true,
        FORCE_BODY: true,
        ALLOWED_TAGS: [
            'a', 'audio', 'blockquote', 'br', 'caption', 'code', 'del', 'div', 'em', 'figcaption', 'figure',
            'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'hr', 'img', 'input', 'label', 'li', 'mark', 'ol', 'p',
            'pre', 's', 'source', 'span', 'strong', 'sub', 'sup', 'table', 'tbody', 'td', 'tfoot', 'th',
            'thead', 'tr', 'u', 'ul', 'video'
        ],
        ADD_FORBID_CONTENTS: ['form', 'object'],
        ALLOWED_ATTR: ['class', 'style', 'title'],
        ADD_ATTR: (name, tag) => Object.hasOwn(attributes, tag) && attributes[tag].includes(name),
        // Local object URLs and raster posters are validated per attribute below.
        ALLOWED_URI_REGEXP: /^(?:https?:\/\/|mailto:|tel:|blob:|data:image\/|[^a-z]|[a-z+.\-]+(?:[^a-z+.\-:]|$))/i
    });
    purifier.addHook('uponSanitizeAttribute', (_, attr) => {
        if (attr.attrName === 'style') {
            attr.attrValue = sanitizeStyle(attr.attrValue);
            attr.keepAttr = !!attr.attrValue;
        } else if (['href', 'src', 'poster'].includes(attr.attrName)) {
            attr.attrValue = attr.attrValue.replace(/[\u0000-\u001F\u007F]+/g, '').trim();
            attr.keepAttr = allowedUrl(attr.attrName, attr.attrValue);
        }
    });
    purifier.addHook('afterSanitizeAttributes', node => {
        if (node.localName === 'input') {
            if (node.type !== 'checkbox') node.remove();
            else node.setAttribute('disabled', '');
        } else if (node.localName === 'a') {
            if (node.hasAttribute('href') && node.getAttribute('target') === '_blank') {
                node.setAttribute('rel', 'noopener noreferrer nofollow');
            } else {
                node.removeAttribute('target');
            }
        }
    });
    return purifier;
}

let sanitizer;
const cleanContent = html => {
    if (!html || typeof window === 'undefined') return null;
    sanitizer ??= createSanitizer();
    return sanitizer.sanitize(html);
};

export const sanitizeContentHtml = (html = '') => cleanContent(html)?.innerHTML ?? escapeHtml(html);

const highlightCode = (code = '', lang = '') => {
    if (lang && hljs.getLanguage(lang)) {
        try {
            return hljs.highlight(code, { language: lang, ignoreIllegals: true }).value;
        } catch (error) {
            console.warn('代码高亮失败:', error);
        }
    }

    return escapeHtml(code);
};

const resolveCodeLanguage = (...elements) => {
    for (const element of elements) {
        if (!element) continue;

        const classNames = Array.from(element.classList || []);
        for (const className of classNames) {
            const match = className.match(CODE_LANGUAGE_RE);
            if (match?.[1]) {
                return match[1].toLowerCase();
            }
        }

        const dataLanguage = element.getAttribute?.('data-language') || element.getAttribute?.('language');
        if (dataLanguage) {
            return dataLanguage.toLowerCase();
        }
    }

    return '';
};

const normalizeHeadingAnchors = (root) => {
    const headingOccurrences = new Map();

    root.querySelectorAll('h1, h2, h3, h4, h5, h6').forEach((heading, index) => {
        heading.id = createHeadingId(heading.textContent || '', headingOccurrences, `section-${index + 1}`);
    });
};

const findTaskMarkerTextNode = (node) => {
    for (const child of Array.from(node.childNodes || [])) {
        if (child.nodeType === TEXT_NODE) {
            if (child.textContent?.trim()) {
                return child;
            }

            continue;
        }

        if (child.nodeType !== ELEMENT_NODE) {
            continue;
        }

        const tagName = child.tagName.toLowerCase();

        if (tagName === 'ul' || tagName === 'ol') {
            return null;
        }

        const nestedTextNode = findTaskMarkerTextNode(child);

        if (nestedTextNode) {
            return nestedTextNode;
        }

        if (child.textContent?.trim()) {
            return null;
        }
    }

    return null;
};

const resolveTaskItemMarker = (listItem) => {
    const textNode = findTaskMarkerTextNode(listItem);

    if (!textNode) {
        return null;
    }

    const match = textNode.textContent?.match(TASK_LIST_MARKER_RE);

    if (!match) {
        return null;
    }

    return {
        checked: match[1].toLowerCase() === 'x',
        textNode
    };
};

const buildTaskItemCheckbox = (doc, checked) => {
    const label = doc.createElement('label');
    const checkbox = doc.createElement('input');
    const marker = doc.createElement('span');

    checkbox.type = 'checkbox';
    checkbox.setAttribute('disabled', '');

    if (checked) {
        checkbox.setAttribute('checked', 'checked');
    }

    label.append(checkbox, marker);

    return label;
};

const isTaskItemBlockNode = (node) => (
    node.nodeType === ELEMENT_NODE
    && TASK_ITEM_BLOCK_TAGS.has(node.tagName.toLowerCase())
);

const normalizeTaskItemContent = (doc, content) => {
    let paragraph = null;

    Array.from(content.childNodes).forEach((node) => {
        if (node.nodeType === TEXT_NODE && !node.textContent?.trim()) {
            node.remove();
            return;
        }

        if (isTaskItemBlockNode(node)) {
            paragraph = null;
            return;
        }

        if (!paragraph) {
            paragraph = doc.createElement('p');
            content.insertBefore(paragraph, node);
        }

        paragraph.appendChild(node);
    });

    const firstContentNode = Array.from(content.childNodes).find((node) => (
        node.nodeType !== TEXT_NODE || node.textContent?.trim()
    ));

    if (!firstContentNode || !isTaskItemBlockNode(firstContentNode) || firstContentNode.tagName.toLowerCase() !== 'p') {
        content.insertBefore(doc.createElement('p'), content.firstChild);
    }
};

const enhanceTaskLists = (doc, root) => {
    root.querySelectorAll('ul').forEach((list) => {
        if (list.getAttribute('data-type') === 'taskList') {
            return;
        }

        const listItems = Array.from(list.children).filter((child) => child.tagName === 'LI');

        if (!listItems.length || listItems.length !== list.children.length) {
            return;
        }

        const taskMarkers = listItems.map(resolveTaskItemMarker);

        if (taskMarkers.some((marker) => !marker)) {
            return;
        }

        list.setAttribute('data-type', 'taskList');

        listItems.forEach((listItem, index) => {
            const taskMarker = taskMarkers[index];

            taskMarker.textNode.textContent = taskMarker.textNode.textContent.replace(TASK_LIST_MARKER_RE, '');
            listItem.setAttribute('data-type', 'taskItem');
            listItem.setAttribute('data-checked', String(taskMarker.checked));

            const content = doc.createElement('div');

            while (listItem.firstChild) {
                content.appendChild(listItem.firstChild);
            }

            normalizeTaskItemContent(doc, content);
            listItem.append(buildTaskItemCheckbox(doc, taskMarker.checked), content);
        });
    });
};

const enhanceCodeBlocks = (doc, root) => {
    root.querySelectorAll('pre').forEach((pre) => {
        if (pre.parentElement?.classList.contains('code-block-wrapper')) {
            return;
        }

        let code = pre.querySelector('code');
        if (!code) {
            code = doc.createElement('code');
            code.textContent = pre.textContent || '';
            pre.textContent = '';
            pre.appendChild(code);
        }

        const language = resolveCodeLanguage(code, pre) || 'text';

        if (language !== 'text') {
            code.innerHTML = highlightCode(code.textContent || '', language);
            pre.classList.add('hljs');
        }

        const wrapper = doc.createElement('div');
        wrapper.className = 'code-block-wrapper';

        const header = doc.createElement('div');
        header.className = 'code-header';

        const langLabel = doc.createElement('span');
        langLabel.className = 'code-lang';
        langLabel.textContent = language;

        const copyButton = doc.createElement('button');
        copyButton.type = 'button';
        copyButton.className = 'copy-btn';
        copyButton.textContent = '复制';

        header.append(langLabel, copyButton);
        pre.parentNode?.insertBefore(wrapper, pre);
        wrapper.append(header, pre);
    });
};

const enhanceTables = (doc, root) => {
    root.querySelectorAll('table').forEach((table) => {
        if (table.parentElement?.classList.contains('table-scroll')) {
            return;
        }

        const wrapper = doc.createElement('div');
        wrapper.className = 'table-scroll';
        table.parentNode?.insertBefore(wrapper, table);
        wrapper.appendChild(table);
    });
};

const enhanceMedia = (root) => {
    root.querySelectorAll('img').forEach((image) => {
        if (!image.hasAttribute('loading')) {
            image.setAttribute('loading', 'lazy');
        }

        if (!image.hasAttribute('decoding')) {
            image.setAttribute('decoding', 'async');
        }
    });
};

export const enhanceContentHtml = (html = '', options = {}) => {
    const { target = 'viewer' } = options;

    const root = cleanContent(html);
    if (!root) return escapeHtml(html);
    const doc = root.ownerDocument;
    enhanceTaskLists(doc, root);

    if (target !== 'viewer') {
        return root.innerHTML;
    }

    normalizeHeadingAnchors(root);
    enhanceCodeBlocks(doc, root);
    enhanceTables(doc, root);
    enhanceMedia(root);

    return root.innerHTML;
};

export const buildRichTextHtml = (content = '', sourceFormat = 'html', options = {}) => {
    if (!content) {
        return '';
    }

    const normalizedHtml = sourceFormat === 'markdown'
        ? parseMarkdownToHtml(content)
        : content;

    return enhanceContentHtml(normalizedHtml, options);
};

const splitStreamingMarkdownContent = (content = '') => {
    const normalized = String(content || '').replace(/\r\n/g, '\n');
    const lines = normalized.split('\n');
    let activeFence = null;

    lines.forEach((line, index) => {
        const match = line.match(CODE_FENCE_LINE_RE);
        if (!match) {
            return;
        }

        if (activeFence) {
            activeFence = null;
            return;
        }

        activeFence = {
            startLineIndex: index,
            language: (match[1] || '').trim().toLowerCase()
        };
    });

    if (!activeFence) {
        return {
            stableMarkdown: normalized,
            unstableTailHtml: ''
        };
    }

    const stableMarkdown = lines.slice(0, activeFence.startLineIndex).join('\n');
    const codeContent = lines.slice(activeFence.startLineIndex + 1).join('\n');
    const escapedCodeContent = escapeHtml(codeContent);

    return {
        stableMarkdown,
        unstableTailHtml: `<pre data-streaming-incomplete="true"><code>${escapedCodeContent}</code></pre>`
    };
};

export const buildStreamingRichTextHtml = (content = '', sourceFormat = 'html', options = {}) => {
    if (!content) {
        return '';
    }

    if (sourceFormat !== 'markdown') {
        return buildRichTextHtml(content, sourceFormat, options);
    }

    const { stableMarkdown, unstableTailHtml } = splitStreamingMarkdownContent(content);
    const stableHtml = stableMarkdown ? parseMarkdownToHtml(stableMarkdown) : '';
    const normalizedHtml = `${stableHtml}${unstableTailHtml}`;

    return enhanceContentHtml(normalizedHtml, options);
};

export const buildRichTextEditorHtml = (content = '', sourceFormat = 'html') => buildRichTextHtml(content, sourceFormat, {
    target: 'editor'
});
