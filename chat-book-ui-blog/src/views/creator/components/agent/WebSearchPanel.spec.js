// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import request from '@/utils/http.js';
import WebSearchPanel from './WebSearchPanel.vue';
vi.mock('@/utils/http.js', () => ({ default: { post: vi.fn() } }));
it('searches only the entered terms and lets the author select a citation', async () => {
    const hit = { title: '示例来源', url: 'https://example.com/a', snippet: '<script>example</script>' };
    request.post.mockResolvedValue([hit]);
    const panel = mount(WebSearchPanel, { props: { sessionId: 13 } });
    expect(request.post).not.toHaveBeenCalled();
    await panel.get('input').setValue('公开主题');
    await panel.get('form').trigger('submit');
    await flushPromises();
    expect(request.post).toHaveBeenCalledWith('/agent/tools/web-search', { sessionId: 13, query: '公开主题' });
    expect(panel.text()).toContain('未读取原文');
    expect(panel.find('script').exists()).toBe(false);
    await panel.get('li button').trigger('click');
    expect(panel.emitted('cite')[0]).toEqual([hit]);
});
