// @vitest-environment jsdom
import { mount, flushPromises } from '@vue/test-utils';
import { afterEach, describe, expect, it } from 'vitest';
import { confirmations, settleConfirmation } from '@/utils/feedback.js';
import WritingPermissionPicker from './WritingPermissionPicker.vue';

let picker;
afterEach(() => {
    picker?.unmount();
    settleConfirmation('cancel');
});

describe('writing permission picker', () => {
    it('explains full access before changing the account and never submits on cancel', async () => {
        picker = mount(WritingPermissionPicker, { attachTo: document.body });
        const trigger = picker.get('.permission-trigger');
        await trigger.trigger('click');
        const options = () => document.querySelectorAll('.permission-menu [role=menuitemradio]');
        expect(options()[0].getAttribute('aria-checked')).toBe('true');
        options()[1].click();
        await flushPromises();
        expect(confirmations[0]).toMatchObject({ type: 'danger', confirmButtonText: '确认' });
        expect(confirmations[0].message).toContain('删除草稿');
        expect(confirmations[0].message).toContain('所有对话');
        settleConfirmation('cancel');
        await flushPromises();
        expect(picker.emitted('select')).toBeUndefined();
        await trigger.trigger('click');
        options()[1].click();
        settleConfirmation('confirm');
        await flushPromises();
        expect(picker.emitted('select')).toEqual([['full-access']]);
        expect(trigger.text()).toContain('由我确认');
    });

    it('discards a full-access confirmation after the account changes', async () => {
        picker = mount(WritingPermissionPicker, { attachTo: document.body });
        await picker.get('.permission-trigger').trigger('click');
        document.querySelectorAll('.permission-menu [role=menuitemradio]')[1].click();
        await flushPromises();
        localStorage.setItem('token', 'another-account');
        try {
            settleConfirmation('confirm');
            await flushPromises();
            expect(picker.emitted('select')).toBeUndefined();
        } finally {
            localStorage.removeItem('token');
        }
    });

    it('shows the current mode and allows immediate revocation', async () => {
        picker = mount(WritingPermissionPicker, { props: { mode: 'full-access' }, attachTo: document.body });
        const trigger = picker.get('.permission-trigger');
        expect(trigger.attributes('aria-label')).toContain('完全访问');
        await trigger.trigger('keydown', { key: 'ArrowDown' });
        await flushPromises();
        const first = document.querySelector('.permission-menu [role=menuitemradio]');
        expect(document.activeElement).toBe(first);
        first.click();
        expect(picker.emitted('select')).toEqual([['manual']]);
        expect(confirmations).toHaveLength(0);
    });

    it('shows only the two modes and lets the user reselect one after a sync failure', async () => {
        picker = mount(WritingPermissionPicker, { props: { error: true }, attachTo: document.body });
        const trigger = picker.get('.permission-trigger');
        expect(trigger.text()).toContain('权限未同步');
        await trigger.trigger('click');
        const menu = document.querySelector('.permission-menu');
        expect(menu.querySelector('p').textContent).toBe('写作权限');
        expect(menu.querySelector('[role=menuitem]')).toBeNull();
        const options = menu.querySelectorAll('[role=menuitemradio]');
        expect(options).toHaveLength(2);
        expect(menu.querySelector('[aria-checked=true]')).toBeNull();
        options[0].click();
        expect(picker.emitted('select')).toEqual([['manual']]);
    });
});
