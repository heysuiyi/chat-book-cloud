// @vitest-environment jsdom
import { enableAutoUnmount, mount } from '@vue/test-utils';
import { afterEach, expect, it } from 'vitest';
import { createMemoryHistory, createRouter, RouterView } from 'vue-router';
import BlogLayout from './BlogLayout.vue';

enableAutoUnmount(afterEach);

it('moves focus from the skip link to the routed main content without changing the URL', async () => {
    const router = createRouter({
        history: createMemoryHistory(),
        routes: [
            {
                path: '/',
                component: BlogLayout,
                children: [{ path: '', component: { template: '<h1>文章列表</h1>' } }]
            }
        ]
    });
    await router.push('/?tag=vue#articles');
    const wrapper = mount(RouterView, {
        attachTo: document.body,
        global: { plugins: [router], stubs: ['WorkspaceNavigation', 'SiteFooter'] }
    });
    const main = wrapper.get('main#workspace-main');

    expect(wrapper.findAll('main')).toHaveLength(1);
    expect(main.get('h1').text()).toBe('文章列表');
    await wrapper.get('a[href="#workspace-main"]').trigger('click');

    expect(document.activeElement).toBe(main.element);
    expect(router.currentRoute.value.fullPath).toBe('/?tag=vue#articles');
});
