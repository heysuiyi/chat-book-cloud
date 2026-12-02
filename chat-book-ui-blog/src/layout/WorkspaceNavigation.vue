<template>
    <div class="workspace-navigation" @keydown.esc="closeMobilePanel">
        <div class="workspace-rail">
            <RouterLink class="rail-brand" :to="{ name: 'Home' }" aria-label="ChatBook 首页">
                <img :src="logoUrl" alt="" />
            </RouterLink>

            <nav class="rail-links" aria-label="主导航">
                <RouterLink v-for="item in sections" :key="item.id" class="rail-link" :to="{ name: item.route }"
                    active-class="" exact-active-class="" :class="{ 'is-selected': section === item.id }"
                    :aria-label="item.label" :title="item.label">
                    <el-icon aria-hidden="true"><component :is="item.icon" /></el-icon>
                </RouterLink>
            </nav>

            <button v-if="panelTitle" ref="panelToggle" class="rail-utility" type="button"
                :aria-label="panelOpen ? '收起二级导航' : '展开二级导航'"
                :title="panelOpen ? '收起二级导航' : '展开二级导航'"
                :aria-expanded="panelOpen" aria-controls="workspace-section-nav" @click="togglePanel">
                <el-icon><component :is="panelOpen ? Fold : Expand" /></el-icon>
            </button>

            <div class="rail-bottom">
                <button class="rail-utility" type="button" aria-label="全站搜索" title="全站搜索" @click="searchOpen = true">
                    <el-icon><Search /></el-icon>
                </button>
                <el-dropdown v-if="signedIn" placement="right-end" trigger="click" @command="accountAction">
                    <button class="rail-utility" type="button" aria-label="账户菜单" title="账户菜单">
                        <el-avatar :size="28" :src="profile?.photo">{{ profile?.username?.slice(0, 1) || '我' }}</el-avatar>
                    </button>
                    <template #dropdown>
                        <el-dropdown-menu>
                            <el-dropdown-item command="Profile">个人信息</el-dropdown-item>
                            <el-dropdown-item command="logout">退出登录</el-dropdown-item>
                        </el-dropdown-menu>
                    </template>
                </el-dropdown>
                <RouterLink v-else class="rail-utility" :to="{ name: 'Login' }" aria-label="登录或注册" title="登录 / 注册">
                    <el-icon><User /></el-icon>
                </RouterLink>
            </div>
        </div>

        <button v-if="compact && panelOpen" class="workspace-backdrop" type="button"
            tabindex="-1" aria-label="关闭二级导航" @click="closeMobilePanel"></button>

        <aside v-if="panelTitle" v-show="panelOpen" id="workspace-section-nav" class="workspace-section-nav"
            :class="{ 'is-open': panelOpen }">
            <nav :aria-label="panelTitle" class="section-nav" :class="{ 'section-nav--articles': section === 'articles' }">
                <h2 class="section-title">{{ panelTitle }}</h2>
                <template v-if="section === 'articles'">
                    <RouterLink class="section-link section-article-link section-article-archive" :to="{ name: 'Home' }"
                        active-class="" exact-active-class="is-current">
                        <span class="section-board-icon" aria-hidden="true"><el-icon><Collection /></el-icon></span>
                        全部文章
                    </RouterLink>
                    <ul class="section-boards">
                        <li v-for="board in articleBoards" :key="board.slug">
                            <RouterLink class="section-link section-article-link" :to="boardLocation(board)"
                                active-class="" exact-active-class="is-current">
                                <span class="section-board-icon" :data-tone="board.tone" aria-hidden="true">
                                    <el-icon><component :is="boardIcons[board.slug] || Folder" /></el-icon>
                                </span>
                                {{ board.title }}
                            </RouterLink>
                        </li>
                    </ul>
                </template>
                <div v-else-if="section === 'chat'" id="workspace-chat-conversations"></div>
                <template v-else>
                    <RouterLink class="section-link section-create" :to="{ name: 'Write' }" active-class="" exact-active-class="is-current">
                        <el-icon><Plus /></el-icon> 写文章
                    </RouterLink>
                    <RouterLink v-for="item in creationLinks" :key="item.route" class="section-link"
                        :to="{ name: item.route }" active-class="" exact-active-class="is-current"
                        :class="{ 'is-current': item.route === 'AgentStudio' && route.name === 'AgentStudio' }">
                        <el-icon><component :is="item.icon" /></el-icon>{{ item.label }}
                    </RouterLink>
                </template>
            </nav>
        </aside>

        <el-dialog v-model="searchOpen" title="搜索文章" width="min(440px, calc(100vw - 32px))" append-to-body>
            <form class="workspace-search" role="search" @submit.prevent="search">
                <el-input v-model="keyword" maxlength="100" aria-label="文章关键词" placeholder="输入关键词" autofocus />
                <el-button type="primary" native-type="submit">搜索</el-button>
            </form>
        </el-dialog>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
    Bell, Box, ChatDotRound, Clock, Collection, Compass, DataAnalysis, Document, DocumentCopy, EditPen,
    Expand, Fold, Folder, MagicStick, Monitor, Plus, Search, User
} from '@element-plus/icons-vue';
import { articleBoards, boardLocation } from '@/views/article/_domain/boards.js';
import { getUserBySelf } from '@/views/user/_domain/user.js';
import { getAccessToken, logoutAndRevoke } from '@/utils/token.js';

const sections = [
    { id: 'articles', label: '文章', route: 'Home', icon: Document, panel: '文章分类' },
    { id: 'chat', label: '聊天', route: 'Chat', icon: ChatDotRound, panel: '会话列表' },
    { id: 'notifications', label: '通知', route: 'Message', icon: Bell },
    { id: 'history', label: '历史', route: 'History', icon: Clock },
    { id: 'create', label: '创作', route: 'CreativeHome', icon: EditPen, panel: '创作中心' }
];

const logoUrl = import.meta.env.BASE_URL + 'favicon.svg';
const boardIcons = { software: Monitor, everyday: Box, thinking: Compass };
const creationLinks = [
    { route: 'CreativeHome', label: '数据统计', icon: DataAnalysis },
    { route: 'Content', label: '内容管理', icon: Document },
    { route: 'Drafts', label: '草稿箱', icon: DocumentCopy },
    { route: 'AgentStudio', label: 'AI 创作', icon: MagicStick }
];

const route = useRoute();
const router = useRouter();
const section = computed(() => route.meta.section);
const panelTitle = computed(() => sections.find((item) => item.id === section.value)?.panel);
const compactQuery = window.matchMedia('(max-width: 820px)');
const compact = ref(compactQuery.matches);
const desktopOpen = ref(true);
const mobileOpen = ref(false);
const panelToggle = ref(null);
const panelOpen = computed(() => compact.value ? mobileOpen.value : desktopOpen.value);
const searchOpen = ref(false);
const keyword = ref('');
const signedIn = ref(Boolean(getAccessToken()));
const profile = ref(null);
watch(() => route.path, () => {
    mobileOpen.value = compact.value && section.value === 'chat';
    if (!compact.value && section.value === 'chat') desktopOpen.value = true;
}, { immediate: true });

function resizeNavigation(event) {
    compact.value = event.matches;
    mobileOpen.value = false;
}

onMounted(async () => {
    compactQuery.addEventListener('change', resizeNavigation);
    if (signedIn.value) {
        try {
            profile.value = await getUserBySelf();
        } catch {
            signedIn.value = Boolean(getAccessToken());
        }
    }
});

onBeforeUnmount(() => compactQuery.removeEventListener('change', resizeNavigation));

async function togglePanel() {
    if (!compact.value) {
        desktopOpen.value = !desktopOpen.value;
        return;
    }
    if (mobileOpen.value) {
        closeMobilePanel();
        return;
    }
    await openMobilePanel();
}

async function openMobilePanel() {
    if (!compact.value || mobileOpen.value) return;
    mobileOpen.value = true;
    await nextTick();
    document.querySelector('#workspace-section-nav :is(a, button)')?.focus();
}

function closeMobilePanel() {
    if (!mobileOpen.value) return;
    mobileOpen.value = false;
    panelToggle.value?.focus();
}

defineExpose({ openMobilePanel, closeMobilePanel });

function search() {
    const value = keyword.value.trim();
    if (!value) return;
    searchOpen.value = false;
    router.push({ name: 'Home', query: { q: value } });
}

async function accountAction(command) {
    if (command === 'logout') {
        await logoutAndRevoke();
        await router.push({ name: 'Login' });
        return;
    }
    router.push({ name: command });
}
</script>

<style scoped>
.workspace-navigation {
    position: sticky;
    top: 0;
    align-self: flex-start;
    display: flex;
    flex-shrink: 0;
    height: 100dvh;
    z-index: 120;
    color: var(--text-color-primary);
}

.workspace-rail {
    position: relative;
    z-index: 2;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8px;
    width: var(--workspace-rail-width);
    padding: 11px 5px 8px;
    background: var(--workspace-rail-surface);
    overflow-y: auto;
    scrollbar-width: none;
}

.rail-brand, .rail-link, .rail-utility {
    display: inline-flex;
    flex-shrink: 0;
    align-items: center;
    justify-content: center;
    width: 100%;
    min-width: 0;
    border: 0;
    border-radius: 9px;
    color: var(--text-color-regular);
    background: transparent;
    cursor: pointer;
    text-decoration: none;
}

.rail-brand { height: 36px; }
.rail-brand img { width: 29px; height: 29px; }
.rail-links, .rail-bottom { display: grid; width: 100%; gap: 4px; }
.rail-link, .rail-utility { font-size: 20px; }
.rail-link { height: 46px; }
.rail-link.is-selected { background: var(--workspace-selection); color: var(--color-primary-active); }
.rail-link :deep(svg path), .rail-utility :deep(svg path) {
    stroke: currentColor;
    stroke-width: 0.3px;
    stroke-linejoin: round;
    vector-effect: non-scaling-stroke;
}
.rail-utility { height: 36px; }
.rail-bottom { margin-top: auto; }
.rail-link:not(.is-selected):hover, .rail-utility:hover, .section-link:hover {
    background: var(--workspace-hover);
    color: var(--text-color-primary);
}

.workspace-section-nav {
    width: var(--workspace-panel-width);
    background: var(--workspace-panel-surface);
    overflow: auto;
    overscroll-behavior: contain;
}

.section-nav { padding: 23px 12px; }
.section-title { margin: 0 8px 19px; font-size: 17px; font-weight: 700; }
.section-link {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 36px;
    margin-block: 3px;
    padding: 7px 9px;
    color: var(--text-color-regular);
    border-radius: 7px;
    font-size: 13px;
    text-decoration: none;
}
.section-link.is-current { background: var(--workspace-selection); color: var(--text-color-primary); font-weight: 650; }
.section-link .el-icon { flex: 0 0 15px; font-size: 15px; text-align: center; color: var(--text-color-secondary); }
.section-nav--articles { padding: 24px 14px; }
.section-nav--articles .section-title {
    margin: 0 8px 15px;
    color: var(--text-color-regular);
    font-size: 15px;
}
.section-boards {
    display: grid;
    gap: 3px;
    margin: 12px 0 0;
    list-style: none;
}
.section-article-link {
    min-height: 44px;
    margin: 0;
    padding: 6px 8px;
    border-radius: 10px;
    font-size: 14px;
    line-height: 1.35;
}
.section-article-archive {
    background: color-mix(in srgb, var(--bg-color-white) 57%, var(--workspace-panel-surface));
    font-weight: 600;
}
.section-article-link.is-current {
    color: var(--color-primary-active);
}
.section-board-icon {
    --board-icon-color: var(--text-color-secondary);
    flex: 0 0 28px;
    height: 28px;
    display: grid;
    place-items: center;
    border-radius: 7px;
    background: color-mix(in srgb, var(--board-icon-color) 12%, var(--workspace-panel-surface));
    color: var(--board-icon-color);
}
.section-board-icon .el-icon { color: inherit; }
.section-board-icon[data-tone='blue'] { --board-icon-color: #405e9c; }
.section-board-icon[data-tone='green'] { --board-icon-color: #3e6d56; }
.section-board-icon[data-tone='purple'] { --board-icon-color: #71508e; }
.section-article-link.is-current .section-board-icon {
    --board-icon-color: var(--color-primary-active);
    background: color-mix(in srgb, var(--color-primary) 17%, var(--bg-color-white));
}
.section-create { background: var(--workspace-hover); margin-bottom: 12px; }
.workspace-search { display: flex; gap: 8px; }
.workspace-backdrop { display: none; }

.workspace-navigation :is(a, button):focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }

@media (max-width: 820px) {
    .workspace-section-nav {
        position: fixed;
        inset: 0 auto 0 var(--workspace-rail-width);
        z-index: 1;
        width: min(var(--workspace-panel-width), calc(100vw - var(--workspace-rail-width) - 28px));
        box-shadow: var(--box-shadow-base);
    }
    .workspace-backdrop {
        display: block;
        position: fixed;
        inset: 0 0 0 var(--workspace-rail-width);
        border: 0;
        background: color-mix(in srgb, var(--text-color-primary) 19%, transparent);
    }
}
</style>
