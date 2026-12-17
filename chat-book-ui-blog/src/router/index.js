import { createWebHistory, createRouter } from 'vue-router';
import { loginLocation } from './login-return.js';

const articleBrowserMeta = { articleBrowser: true, section: 'articles' };
const creativeMeta = { requiresAuth: true, section: 'create' };
const editorMeta = { requiresAuth: true, section: 'articles', showFooter: false };

const routes = [
    {
        path: '/',
        name: 'app-root',
        component: () => import('@/layouts/BlogLayout.vue'),
        children: [
            // ----- Common Layout Routes -----
            {
                path: '',
                name: 'Home',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            },
            {
                path: 'c/:slug',
                name: 'CategoryArticles',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            },
            {
                path: 'learn',
                name: 'Learn',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            },
            {
                path: 'practice',
                name: 'Practice',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            },
            {
                path: 'tags',
                name: 'Tags',
                redirect: (to) => ({ name: 'Home', query: to.query })
            },
            {
                path: 'tag/:tagName',
                name: 'TagArticles',
                redirect: (to) => ({ name: 'Home', query: { ...to.query, tag: to.params.tagName } })
            },
            {
                path: 'backend',
                name: 'Backend',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            }, 
            {
                path: 'frontend',
                name: 'Frontend',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            }, 
            {
                path: 'mysql',
                name: 'Mysql',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            },
            {
                path: 'algorithm',
                name: 'Algorithm',
                component: () => import('@/views/home/Home.vue'),
                meta: articleBrowserMeta
            },
            {
                path: 'article/:id',
                name: 'Article',
                component: () => import('@/views/article/Article.vue'),
                meta: { section: 'articles' }
            },
            {
                path: 'favorites',
                name: 'Favorites',
                component: () => import('@/views/home/Home.vue'),
                meta: { ...articleBrowserMeta, requiresAuth: true }
            },
            {
                path: 'message',
                name: 'Message',
                component: () => import('@/views/chat/Message.vue'),
                meta: { requiresAuth: true, section: 'articles' }
            },
            {
                path: 'history',
                name: 'History',
                component: () => import('@/views/user/UserHistory.vue'),
                meta: { requiresAuth: true, section: 'articles' }
            },
            {
                path: 'people/:userId',
                name: 'PublicProfile',
                component: () => import('@/views/user/PublicProfile.vue'),
                meta: { section: 'articles' }
            },
            {
                path: 'profile',
                name: 'Profile',
                component: () => import('@/views/user/UserProfile.vue'),
                meta: { requiresAuth: true, section: 'account' }
            },
            {
                path: 'profile/edit',
                name: 'ProfileEdit',
                component: () => import('@/views/user/UserProfileEdit.vue'),
                meta: { requiresAuth: true, section: 'account' }
            },
            {
                path: 'profile/topics',
                name: 'ReaderTopics',
                component: () => import('@/views/user/ReaderTopicSettings.vue'),
                meta: { requiresAuth: true, section: 'account' }
            },
            {
                path: 'profile/recommendation-feedback',
                name: 'ReaderRecommendationFeedback',
                component: () => import('@/views/user/ReaderRecommendationFeedback.vue'),
                meta: { requiresAuth: true, section: 'account' }
            },
            {
                path: 'chat',
                name: 'Chat',
                component: () => import('@/views/chat/Chat.vue'),
                meta: { requiresAuth: true, section: 'chat', showFooter: false },
                children: [
                    {
                        path: 'people',
                        alias: '/people',
                        name: 'UserSearch',
                        component: () => import('@/views/user/UserSearch.vue')
                    },
                    {
                        path: 'people/:userId',
                        name: 'ChatPublicProfile',
                        component: () => import('@/views/user/PublicProfile.vue')
                    }
                ]
            },
            // ----- Search Layout Routes -----
            {
                path: 'search/list/:keyValue',
                name: 'List',
                redirect: (to) => ({ name: 'Home', query: { ...to.query, q: to.params.keyValue } })
            },
            // ----- Creative Layout Routes -----
            {
                path: 'creative',
                name: 'CreativeHome',
                component: () => import('@/views/creator/Creative.vue'),
                meta: creativeMeta
            },
            {
                path: 'creative/content',
                name: 'Content',
                component: () => import('@/views/article/Content.vue'),
                meta: creativeMeta
            },
            {
                path: 'creative/books/check',
                name: 'BookCheck',
                component: () => import('@/views/creator/BookCheck.vue'),
                meta: creativeMeta
            },
            {
                path: 'creative/books/editions/:editionId?',
                name: 'BookEdition',
                component: () => import('@/views/creator/BookEdition.vue'),
                meta: creativeMeta
            },
            {
                path: 'creative/drafts',
                name: 'Drafts',
                component: () => import('@/views/creator/DraftBox.vue'),
                meta: { ...creativeMeta, section: 'articles' }
            },
            {
                path: 'creative/models',
                name: 'AgentModels',
                component: () => import('@/views/creator/AgentModelSettings.vue'),
                meta: { requiresAuth: true, section: 'agent', showFooter: false, hideSectionPanel: true }
            },
            {
                path: 'creative/agent/:sessionId?',
                name: 'AgentStudio',
                component: () => import('@/views/creator/AgentStudio.vue'),
                meta: { requiresAuth: true, section: 'agent', showFooter: false, showProgress: false }
            },
            // ----- Less Layout Routes -----
            {
                path: 'text',
                name: 'Write',
                component: () => import('@/views/creator/Text.vue'),
                meta: editorMeta
            },
            {
                path: 'text/:id',
                name: 'Edit',
                component: () => import('@/views/creator/Text.vue'),
                meta: editorMeta
            },
            {
                path: 'text/:id/revision/:moderationId',
                name: 'EditModerationRevision',
                component: () => import('@/views/creator/Text.vue'),
                props: { revisionMode: true },
                meta: editorMeta
            }
        ]
    },
    // Login remains standalone full page
    {
        path: '/login',
        name: 'Login',
        component: () => import('@/views/user/UserLogin.vue')
    }
]

const router = createRouter({
    history: createWebHistory(),
    routes,
    scrollBehavior(to, from, savedPosition) {
        if (savedPosition) return savedPosition;
        if (to.path !== from.path || to.meta.articleBrowser) {
            return { top: 0 };
        }
    }
});

// Route Guard
router.beforeEach((to) => {
    const token = localStorage.getItem('token');
    const requiresAuth = to.matched.some(record => record.meta.requiresAuth);

    if (requiresAuth && !token) {
        return loginLocation(to);
    }
});

export default router;
