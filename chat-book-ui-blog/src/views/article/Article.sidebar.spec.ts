/**
 * @vitest-environment jsdom
 */
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createRouter, createWebHistory } from 'vue-router';
import { ref } from 'vue';
import Article from './Article.vue';
import { getPublicProfile } from '@/views/user/_domain/user.js';

enableAutoUnmount(afterEach);

Object.defineProperty(window, 'innerWidth', {
    writable: true,
    configurable: true,
    value: 1200
});

let articleLogicMock;

vi.mock('./_hooks/useArticleLogic.js', () => ({
    useArticleLogic: () => articleLogicMock
}));

vi.mock('@/views/user/_domain/user.js', () => ({
    getPublicProfile: vi.fn()
}));

vi.mock('@/components/common/rich-text/content-pipeline.js', () => ({
    buildRichTextHtml: vi.fn((html) => html)
}));

vi.mock('@/composables/useSiteTheme.js', () => ({
    useSiteTheme: () => ({
        articleTheme: ref('light')
    })
}));

const router = createRouter({
    history: createWebHistory(),
    routes: [
        { path: '/article/:id', component: Article },
        { path: '/people/:userId', name: 'PublicProfile', component: { template: '<div />' } }
    ]
});

const buildLogicMock = () => ({
    article: ref({
        title: 'Test Article',
        content: '<h2>Intro</h2>',
        userName: 'Test User',
        authorAvatar: '',
        createTime: '2026-03-21 10:00:00',
        viewCount: 128,
        userId: 2,
        authorTags: ['Spring Boot', 'Redis']
    }),
    loadFailed: ref(false),
    praiseStat: ref(0),
    collectStat: ref(0),
    activePanel: ref('default'),
    showRightPanel: ref(true),
    authorRelation: ref(-1),
    isSelfAuthor: ref(false),
    authorActionLoading: ref(false),
    rightSidebarWidth: ref(300),
    startResize: vi.fn(),
    queryArticleRequest: vi.fn(),
    handleLike: vi.fn(),
    handleComment: vi.fn(),
    handleFavorite: vi.fn(),
    handleFollow: vi.fn(),
    openDefaultPanel: vi.fn()
});

const mountArticle = () => mount(Article, {
    global: {
        plugins: [router],
        stubs: {
            RichTextViewer: true,
            RelatedCard: true,
            SidebarComment: true,
        }
    }
});

describe('Article.vue Sidebar Layout', () => {
    beforeEach(async () => {
        articleLogicMock = buildLogicMock();
        Object.defineProperty(window, 'innerWidth', {
            writable: true,
            configurable: true,
            value: 1200
        });
        await router.push('/article/1');
        await router.isReady();
    });

    it('renders the author, reading actions and docked contents', async () => {
        const wrapper = mountArticle();
        await wrapper.vm.$nextTick();

        expect(wrapper.find('.author-strip').text()).toContain('Test User');
        expect(wrapper.find('.author-strip a').exists()).toBe(false);
        expect(wrapper.get('.article-actions').text()).not.toContain('AI');
        expect(wrapper.get('.article-actions').text()).toContain('评论');
        expect(wrapper.get('.article-right').attributes('aria-label')).toBe('目录');
        expect(wrapper.get('.article-end').text()).toContain('Spring Boot');
    });

    it('opens the author card from either trigger without leaving the article', async () => {
        vi.mocked(getPublicProfile).mockResolvedValue({ username: 'Test User', profile: 'Writes about Redis.' });
        const wrapper = mountArticle();
        const avatar = wrapper.get('button.author-avatar');
        const name = wrapper.get('button.author-name');

        await avatar.trigger('click');
        await flushPromises();
        expect(avatar.attributes('aria-expanded')).toBe('true');
        expect(wrapper.get('.author-preview').text()).toContain('Writes about Redis.');
        expect(wrapper.get('.author-preview a').attributes('href')).toBe('/people/2');
        expect(router.currentRoute.value.path).toBe('/article/1');

        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
        await wrapper.vm.$nextTick();
        expect(wrapper.find('.author-preview').exists()).toBe(false);

        await name.trigger('click');
        expect(name.attributes('aria-expanded')).toBe('true');
        document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }));
        await wrapper.vm.$nextTick();
        expect(wrapper.find('.author-preview').exists()).toBe(false);
        expect(getPublicProfile).toHaveBeenCalledExactlyOnceWith(2);
    });

    it('keeps the hover card open while moving from the name into it', async () => {
        vi.useFakeTimers();
        try {
            vi.mocked(getPublicProfile).mockResolvedValue({ username: 'Test User' });
            const wrapper = mountArticle();
            const name = wrapper.get('button.author-name');

            await name.trigger('pointerenter', { pointerType: 'mouse' });
            await vi.advanceTimersByTimeAsync(160);
            const card = wrapper.get('.author-preview');
            await name.trigger('pointerleave', { pointerType: 'mouse' });
            await card.trigger('pointerenter', { pointerType: 'mouse' });
            await vi.advanceTimersByTimeAsync(200);
            expect(card.exists()).toBe(true);

            await card.trigger('pointerleave', { pointerType: 'mouse' });
            await vi.advanceTimersByTimeAsync(200);
            expect(wrapper.find('.author-preview').exists()).toBe(false);
        } finally {
            vi.useRealTimers();
        }
    });

    it('starts with a closed panel on narrow screens and exposes the directory action', async () => {
        Object.defineProperty(window, 'innerWidth', {
            writable: true,
            configurable: true,
            value: 800
        });

        const wrapper = mountArticle();
        await wrapper.vm.$nextTick();

        expect(wrapper.classes()).toContain('article-page--compact');
        expect(wrapper.find('.article-right').exists()).toBe(false);
        expect(articleLogicMock.showRightPanel.value).toBe(false);

        const contentsButton = wrapper.get('.article-action[aria-expanded]');
        expect(contentsButton.text()).toBe('目录');
        await contentsButton.trigger('click');
        expect(articleLogicMock.openDefaultPanel).toHaveBeenCalledOnce();
    });

    it('offers a retry without showing the previous article after a load failure', async () => {
        articleLogicMock.loadFailed.value = true;
        const wrapper = mountArticle();
        await flushPromises();
        expect(wrapper.get('[role="alert"]').text()).toContain('文章加载失败');
        expect(wrapper.text()).not.toContain('Test Article');
        await wrapper.get('.ui-request-state button').trigger('click');
        expect(articleLogicMock.queryArticleRequest).toHaveBeenCalledTimes(2);
    });

    it('queries article on mount and on route id change', async () => {
        const wrapper = mountArticle();
        await wrapper.vm.$nextTick();

        expect(articleLogicMock.queryArticleRequest).toHaveBeenCalledTimes(1);

        await router.push('/article/2');
        await wrapper.vm.$nextTick();

        expect(articleLogicMock.queryArticleRequest).toHaveBeenCalledTimes(2);
    });
});
