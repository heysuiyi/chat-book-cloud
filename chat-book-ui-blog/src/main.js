import {createApp} from 'vue'
import '@/styles/index.css'
import Router from "@/router/index.js";
import pinia from '@/store/index.js';
import App from './App.vue'
import { API_CONFIG } from '@/config/index.js'
import { initSiteTheme } from '@/composables/useSiteTheme.js'

const APP_NAME = '平安喜乐'
const ROUTE_TITLES = {
    Home: '全部文章',
    CategoryArticles: '文章分类',
    Learn: '学习',
    Practice: '实战',
    Backend: '后端',
    Frontend: '前端',
    Mysql: 'MySQL',
    Algorithm: '算法',
    Article: '文章详情',
    Message: '消息中心',
    History: '浏览历史',
    Profile: '个人主页',
    ProfileEdit: '编辑资料',
    Chat: '聊天',
    UserSearch: '查找用户',
    ChatPublicProfile: '用户资料',
    CreativeHome: '创作中心',
    Content: '内容管理',
    Drafts: '草稿箱',
    AgentStudio: 'AI 创作',
    Write: '写文章',
    Edit: '编辑文章',
    Login: '登录'
}

const syncDocumentTitle = (route) => {
    const pageTitle = route?.name ? ROUTE_TITLES[route.name] : ''
    document.title = pageTitle ? `${pageTitle} | ${APP_NAME}` : APP_NAME
}

const VISITOR_STORAGE_KEY = 'chat-book-analytics-visitor'

function getAnalyticsVisitor() {
    try {
        const stored = localStorage.getItem(VISITOR_STORAGE_KEY)
        if (stored && /^[0-9a-f]{32}$/.test(stored)) return stored

        const bytes = crypto.getRandomValues(new Uint8Array(16))
        const visitor = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
        localStorage.setItem(VISITOR_STORAGE_KEY, visitor)
        return visitor
    } catch {
        return undefined
    }
}

initSiteTheme()

Router.afterEach((to, from, failure) => {
    if (failure) return

    syncDocumentTitle(to)
    // Count a rendered route once. Filter, search, and anchor changes within it stay on the same page.
    if (!to.name || to.path === from.path && to.name === from.name) return

    const endpoint = `${API_CONFIG.baseURL}/api/interaction/page-view?page=${encodeURIComponent(String(to.name))}`
    const visitor = getAnalyticsVisitor()
    const body = visitor ? new URLSearchParams({ visitor }) : undefined
    void fetch(endpoint, { method: 'POST', credentials: 'omit', keepalive: true, body }).catch(() => {})
})

const app = createApp(App)
app.use(pinia)
app.use(Router)
Router.isReady().then(() => {
    syncDocumentTitle(Router.currentRoute.value)
    app.mount('#app')
})
