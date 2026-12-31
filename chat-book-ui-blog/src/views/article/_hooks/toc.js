import { ref, watch } from 'vue';

// 标题按文档位置递增。光标在首个标题前时，目录仍定位到首项。
export function currentHeading(items, reached) {
    let low = 0;
    let high = items.length;
    while (low < high) {
        const mid = (low + high) >>> 1;
        if (reached(items[mid])) low = mid + 1;
        else high = mid;
    }
    return items[Math.max(0, low - 1)];
}

export function useTocScroll(activeHeading) {
    const content = ref(null);
    watch(activeHeading, () => {
        const container = content.value;
        const active = container?.querySelector('[aria-current="location"]');
        if (!active) return;

        const item = active.getBoundingClientRect();
        const bounds = container.getBoundingClientRect();
        if (item.top < bounds.top || item.bottom > bounds.bottom) {
            container.scrollTop += item.top - bounds.top - (container.clientHeight - item.height) / 2;
        }
    }, { flush: 'post' });
    return content;
}
