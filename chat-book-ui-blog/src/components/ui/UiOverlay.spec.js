// @vitest-environment jsdom
import { enableAutoUnmount, mount } from '@vue/test-utils';
import { nextTick } from 'vue';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { confirmAction, confirmations, settleConfirmation } from '@/utils/feedback.js';
import UiFeedback from './UiFeedback.vue';
import UiOverlay from './UiOverlay.vue';

enableAutoUnmount(afterEach);
const nativeShowModal = HTMLDialogElement.prototype.showModal;
const nativeClose = HTMLDialogElement.prototype.close;

beforeEach(() => {
    HTMLDialogElement.prototype.showModal = function () { this.open = true; };
    HTMLDialogElement.prototype.close = function () { this.open = false; };
});

afterEach(() => {
    while (confirmations.length) settleConfirmation('cancel');
    HTMLDialogElement.prototype.showModal = nativeShowModal;
    HTMLDialogElement.prototype.close = nativeClose;
    vi.restoreAllMocks();
});

function dispatchPoint(element, type, x, y) {
    element.dispatchEvent(new MouseEvent(type, { bubbles: true, clientX: x, clientY: y }));
}

it('only dismisses when a pointer interaction starts and ends on the backdrop', async () => {
    const wrapper = mount(UiOverlay, {
        attachTo: document.body,
        props: { modelValue: true, title: '搜索' },
        slots: { default: '<div>搜索内容</div>' }
    });
    const dialog = document.querySelector('dialog');
    vi.spyOn(dialog, 'getBoundingClientRect').mockReturnValue(DOMRect.fromRect({ x: 20, y: 20, width: 200, height: 120 }));

    dispatchPoint(dialog.querySelector('.ui-overlay__body'), 'pointerdown', 24, 24);
    dispatchPoint(dialog, 'click', 1, 1);
    expect(wrapper.emitted('update:modelValue')).toBeUndefined();

    dispatchPoint(dialog, 'pointerdown', 19, 19);
    dispatchPoint(dialog, 'click', 20, 20);
    expect(wrapper.emitted('update:modelValue')).toBeUndefined();

    await wrapper.setProps({ closeOnClickModal: false });
    dispatchPoint(dialog, 'pointerdown', 1, 1);
    dispatchPoint(dialog, 'click', 1, 1);
    expect(wrapper.emitted('update:modelValue')).toBeUndefined();

    await wrapper.setProps({ dismissible: false, closeOnClickModal: true });
    dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
    dispatchPoint(dialog, 'pointerdown', 1, 1);
    dispatchPoint(dialog, 'click', 1, 1);
    expect(dialog.querySelector('button[aria-label="关闭"]').disabled).toBe(true);
    expect(wrapper.emitted('update:modelValue')).toBeUndefined();

    await wrapper.setProps({ dismissible: true });
    dispatchPoint(dialog, 'pointerdown', 1, 1);
    dispatchPoint(dialog, 'click', 1, 1);
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]]);
});

it('keeps queued confirmations in the same modal and describes each request', async () => {
    mount(UiFeedback, { attachTo: document.body });
    const first = confirmAction('第一条说明', '第一项', { type: 'danger', confirmButtonText: '确认' }).catch(reason => reason);
    const second = confirmAction('第二条说明', undefined, { distinguishCancelAndClose: true }).catch(reason => reason);
    await nextTick();

    const dialog = document.querySelector('dialog[role="alertdialog"]');
    const description = () => document.getElementById(dialog.getAttribute('aria-describedby'));
    expect(dialog.open).toBe(true);
    expect(description().textContent).toBe('第一条说明');

    const confirm = dialog.querySelector('.ui-confirm-actions .is-danger');
    expect(confirm.textContent.trim()).toBe('确认');
    expect(confirm.querySelector('svg[aria-hidden="true"]')).not.toBeNull();
    confirm.click();
    expect(await first).toBe('confirm');
    expect(document.querySelector('dialog')).toBe(dialog);
    expect(dialog.open).toBe(true);
    expect(dialog.querySelector('h2').textContent).toBe('确认操作');
    expect(description().textContent).toBe('第二条说明');
    expect(dialog.querySelector('.ui-confirm-actions .is-primary').textContent.trim()).toBe('确定');
    expect(dialog.querySelector('.ui-confirm-actions svg')).toBeNull();
    expect(document.activeElement).toBe(dialog.querySelector('button[autofocus]'));

    dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
    expect(await second).toBe('close');
    expect(document.querySelector('dialog')).toBeNull();
});
