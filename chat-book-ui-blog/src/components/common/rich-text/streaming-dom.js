// The template is populated only with HTML already processed by the rich-text pipeline.
const textRuns = new WeakSet();
const plainTextParents = 'pre, code, button, table, thead, tbody, tfoot, tr, ul, ol';

function appendInk(run, text) {
    if (!text.trim()) {
        run.append(text);
        return;
    }

    const ink = run.ownerDocument.createElement('span');
    ink.className = 'stream-ink';
    ink.textContent = text;
    ink.addEventListener('animationend', () => {
        ink.replaceWith(...ink.childNodes);
        run.normalize();
    }, { once: true });
    run.append(ink);
}

function createNode(source, animate) {
    if (source.nodeType === Node.TEXT_NODE && animate) {
        const run = source.ownerDocument.createElement('span');
        textRuns.add(run);
        appendInk(run, source.data);
        return run;
    }
    if (source.nodeType !== Node.ELEMENT_NODE) return source.cloneNode();

    const element = source.cloneNode();
    patchChildren(element, source, animate);
    return element;
}

function isTextContainer(node) {
    return node.nodeType === Node.ELEMENT_NODE && node.matches('li, thead, tbody, tfoot, tr, td, th');
}

function patchNode(current, source, animate) {
    if (source.nodeType === Node.TEXT_NODE && textRuns.has(current)) {
        const previous = current.textContent;
        if (!animate) {
            current.replaceWith(source.cloneNode());
        } else if (source.data.startsWith(previous)) {
            if (source.data.length > previous.length) appendInk(current, source.data.slice(previous.length));
        } else {
            current.textContent = source.data;
        }
        return;
    }

    if (textRuns.has(current) || current.nodeType !== source.nodeType || current.nodeName !== source.nodeName) {
        current.replaceWith(createNode(source, animate));
        return;
    }
    if (current.nodeType !== Node.ELEMENT_NODE) {
        if (current.nodeValue !== source.nodeValue) current.nodeValue = source.nodeValue;
        return;
    }

    if (current.attributes.length !== source.attributes.length
        || Array.from(source.attributes).some(({ name, value }) => current.getAttribute(name) !== value)) {
        current.replaceWith(createNode(source, animate));
        return;
    }

    // Keep the highlighted spans when only the prose after a closed fence changes.
    if (source.nodeName === 'CODE' && source.dataset.highlightLanguage
        && source.textContent === current.textContent) return;
    patchChildren(current, source, animate);
}

function patchChildren(current, source, animate) {
    const existing = Array.from(current.childNodes);
    const animateText = animate && !current.matches?.(plainTextParents);
    const animateListItems = animate && current.matches?.('ul, ol, table, thead, tbody, tfoot, tr');
    Array.from(source.childNodes).forEach((child, index) => {
        const animateChild = animateText || (animateListItems && isTextContainer(child));
        if (existing[index]) patchNode(existing[index], child, animateChild);
        else current.append(createNode(child, animateChild));
    });
    existing.slice(source.childNodes.length).forEach(node => node.remove());
}

async function highlightBlocks(element) {
    const blocks = element.querySelectorAll('pre.hljs code[data-highlight-language]');
    if (!blocks.length) return;

    const { default: common } = await import('highlight.js/lib/common');
    for (const code of blocks) {
        if (code.firstElementChild || !element.contains(code)) continue;
        const language = code.dataset.highlightLanguage;
        try {
            const hljs = common.getLanguage(language) ? common : (await import('highlight.js')).default;
            if (!element.contains(code) || !hljs.getLanguage(language)) continue;
            code.innerHTML = hljs.highlight(code.textContent, { language, ignoreIllegals: true }).value;
        } catch (error) {
            console.warn('代码高亮失败:', language, error);
        }
    }
}

function render(element, value, oldValue) {
    if (!value.animate && !oldValue?.animate) {
        element.innerHTML = value.html;
        return;
    }
    if (!oldValue?.animate) element.replaceChildren();

    const template = element.ownerDocument.createElement('template');
    template.innerHTML = value.html;
    const animate = value.animate
        && !element.ownerDocument.defaultView?.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    patchChildren(element, template.content, animate);
}

function update(element, { value, oldValue }) {
    if (value.html === oldValue?.html && value.animate === oldValue?.animate) return;
    render(element, value, oldValue);
    if (value.html.includes('data-highlight-language')) {
        highlightBlocks(element).catch(error => console.warn('代码高亮失败:', error));
    }
}

export const vRichText = { mounted: update, updated: update };
