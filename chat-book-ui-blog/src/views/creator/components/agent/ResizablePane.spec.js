// @vitest-environment jsdom

import { enableAutoUnmount, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';
import ResizablePane from './ResizablePane.vue';

enableAutoUnmount(afterEach);
afterEach(() => vi.unstubAllGlobals());

function mountPane(props = {}) {
    let measure;
    vi.stubGlobal('ResizeObserver', class {
        constructor(callback) { measure = callback; }
        observe() {}
        disconnect() {}
    });
    const pane = mount(ResizablePane, {
        props: { id: 'pane', label: '大纲', minWidth: 146, maxWidth: width => width * 0.4, ...props }
    });
    const size = () => pane.element.style.getPropertyValue('--pane-width');
    const container = { width: 800 };
    pane.element.parentElement.getBoundingClientRect = () => container;
    pane.element.getBoundingClientRect = () => ({ width: parseFloat(size()) || 200 });
    measure();
    const handle = pane.get('[role="separator"]');
    handle.element.setPointerCapture = vi.fn();
    async function pointer(type, clientX, options = {}) {
        handle.element.dispatchEvent(new PointerEvent(type, {
            pointerId: 1, isPrimary: true, clientX, bubbles: true, cancelable: true, ...options
        }));
        await nextTick();
    }
    async function resize(width) {
        container.width = width;
        measure();
        await nextTick();
    }
    return { pane, handle, pointer, size, resize };
}

describe('ResizablePane', () => {
    it('captures just the primary pointer, clamps both edges and stops on release', async () => {
        const { handle, pointer, size } = mountPane();
        await pointer('pointerdown', 610, { button: 2 });
        await pointer('pointerdown', 610, { isPrimary: false });
        expect(handle.element.setPointerCapture).not.toHaveBeenCalled();
        await pointer('pointerdown', 610);
        expect(handle.element.setPointerCapture).toHaveBeenCalledWith(1);
        await pointer('pointermove', 570);
        expect(size()).toBe('240px');
        await pointer('pointermove', 300, { pointerId: 2 });
        expect(size()).toBe('240px');
        await pointer('pointermove', 300);
        expect(size()).toBe('320px');
        await pointer('pointermove', 780);
        expect(size()).toBe('146px');
        await pointer('pointerup', 780);
        await pointer('pointermove', 600);
        expect(size()).toBe('146px');
        await handle.trigger('dblclick');
        expect(size()).toBe('initial');
    });

    it.each(['pointercancel', 'lostpointercapture'])('ends touch dragging on %s', async type => {
        const { handle, pointer, size } = mountPane();
        await pointer('pointerdown', 600, { pointerType: 'touch' });
        await pointer('pointermove', 540);
        await pointer(type, 540);
        await pointer('pointermove', 510);
        expect(handle.classes()).not.toContain('is-dragging');
        expect(size()).toBe('260px');
    });

    it('keeps a pixel preference through temporary constraints and keyboard changes', async () => {
        const { handle, size, resize } = mountPane();
        expect(handle.attributes('aria-controls')).toBe('pane');
        await handle.trigger('keydown', { key: 'ArrowRight' });
        expect(size()).toBe('190px');
        await handle.trigger('keydown', { key: 'End' });
        expect(size()).toBe('320px');
        await resize(600);
        expect(size()).toBe('240px');
        await resize(1000);
        expect(size()).toBe('320px');
        await handle.trigger('keydown', { key: 'ArrowLeft' });
        expect(size()).toBe('330px');
        await handle.trigger('keydown', { key: 'Enter' });
        expect(size()).toBe('initial');
    });

    it('restores the chosen canvas proportion after leaving single-pane mode', async () => {
        const { pane, pointer, size, resize } = mountPane({ proportional: true, maxWidth: width => width - 288 });
        await pointer('pointerdown', 600);
        await pointer('pointermove', 400);
        await pointer('pointerup', 400);
        expect(size()).toBe('400px');
        await pane.setProps({ disabled: true });
        expect(pane.find('[role="separator"]').exists()).toBe(false);
        await resize(1200);
        await pane.setProps({ disabled: false });
        expect(size()).toBe('600px');
    });
});
