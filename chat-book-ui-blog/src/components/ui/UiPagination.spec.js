// @vitest-environment jsdom
import { enableAutoUnmount, mount } from '@vue/test-utils';
import { afterEach, expect, it } from 'vitest';
import UiPagination from './UiPagination.vue';

enableAutoUnmount(afterEach);

it('identifies the list and updates its page status while preserving the page change events', async () => {
    const wrapper = mount(UiPagination, { props: { label: '草稿分页', total: 16 } });
    const pagination = wrapper.get('nav[aria-label="草稿分页"]');
    const status = pagination.get('[role="status"]');
    const buttons = pagination.findAll('button');
    const previous = buttons[0];
    const next = buttons.at(-1);

    expect(status.text()).toBe('第 1 / 2 页，共 16 条');
    expect(previous.element.disabled).toBe(true);
    expect(pagination.get('[aria-current="page"]').text()).toBe('1');
    await next.trigger('click');
    expect(wrapper.emitted('update:currentPage')).toEqual([[2]]);
    expect(wrapper.emitted('current-change')).toEqual([[2]]);

    await wrapper.setProps({ currentPage: 2, disabled: true });
    expect(status.attributes('aria-busy')).toBe('true');
    expect(previous.element.disabled).toBe(true);
    await previous.trigger('click');
    expect(wrapper.emitted('current-change')).toEqual([[2]]);

    await wrapper.setProps({ disabled: false });
    expect(status.text()).toBe('第 2 / 2 页，共 16 条');
    expect(status.attributes('aria-busy')).toBe('false');
    expect(pagination.get('[aria-current="page"]').text()).toBe('2');
    expect(previous.element.disabled).toBe(false);
    expect(next.element.disabled).toBe(true);
});
