/**
 * @vitest-environment jsdom
 */
import { enableAutoUnmount, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createRouter, createWebHistory } from 'vue-router';
import { ref } from 'vue';
import Article from './Article.vue';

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
    handleAiChat: vi.fn(),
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
            SidebarAI: true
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
        expect(wrapper.get('.author-strip').attributes('href')).toBe('/people/2');
        expect(wrapper.get('.article-actions').text()).toContain('AI');
        expect(wrapper.get('.article-right').attributes('aria-label')).toBe('目录');
        expect(wrapper.get('.article-end').text()).toContain('Spring Boot');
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

    it('queries article on mount and on route id change', async () => {
        const wrapper = mountArticle();
        await wrapper.vm.$nextTick();

        expect(articleLogicMock.queryArticleRequest).toHaveBeenCalledTimes(1);

        await router.push('/article/2');
        await wrapper.vm.$nextTick();

        expect(articleLogicMock.queryArticleRequest).toHaveBeenCalledTimes(2);
    });
});
