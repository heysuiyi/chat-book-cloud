<template>
    <div class="workspace-navigation" :class="{ 'studio-navigation': studio }" @keydown.esc="closeMobilePanel">
        <div class="workspace-rail">
            <RouterLink class="rail-brand" :to="{ name: 'Home' }" aria-label="ChatBook 首页">
                <img :src="logoUrl" alt="" />
            </RouterLink>

            <nav class="rail-links" aria-label="主导航">
                <RouterLink v-for="item in sections" :key="item.id" class="rail-link" :to="{ name: item.route }"
                    active-class="" exact-active-class="" :class="{ 'is-selected': section === item.id }"
                    :aria-label="item.label" :title="item.label" :aria-current="section === item.id ? 'location' : undefined"
                    @click="closeMobilePanel"
                    :aria-describedby="item.id === 'chat' && hasUnreadChat ? 'workspace-chat-unread' : undefined">
                    <span class="rail-tab-icon" aria-hidden="true">
                        <UiIcon>
                            <component :is="item.icon" />
                            <span v-if="item.id === 'chat' && hasUnreadChat" class="rail-unread-dot"></span>
                        </UiIcon>
                    </span>
                    <span class="rail-tab-label">{{ item.label }}</span>
                    <span v-if="item.id === 'chat' && hasUnreadChat" id="workspace-chat-unread" hidden>有未读消息</span>
                </RouterLink>
            </nav>

            <button v-if="compact || panelTitle" ref="panelToggle" class="rail-utility rail-panel-toggle" type="button"
                :aria-label="panelToggleLabel" :title="panelToggleLabel"
                :aria-expanded="panelOpen" aria-controls="workspace-section-nav" @click="togglePanel">
                <span class="rail-tab-icon" aria-hidden="true">
                    <UiIcon><component :is="compact ? Menu : panelOpen ? Fold : Expand" /></UiIcon>
                </span>
                <span class="rail-tab-label">更多</span>
            </button>

            <Teleport defer to="#workspace-menu-utilities" :disabled="!compact">
                <div class="rail-bottom">
                    <button v-if="!studio || !compact" ref="searchButton" class="rail-utility" type="button"
                        :aria-label="searchLabel" :title="searchLabel" @click="openSearch"
                        :aria-haspopup="studio ? undefined : 'dialog'">
                        <UiIcon><Search /></UiIcon>
                        <span class="rail-utility-label">{{ searchLabel }}</span>
                    </button>
                    <UiDropdown v-if="signedIn" class="rail-account" :placement="compact ? 'top-start' : 'right-end'" @command="accountAction">
                        <button class="rail-utility" type="button" aria-label="账户菜单" title="账户菜单"
                            :class="{ 'is-selected': section === 'account' }">
                            <AccountAvatar :size="28" :profile="profile" />
                            <span class="rail-utility-label">账户</span>
                        </button>
                        <template #dropdown>
                            <div class="ui-dropdown-menu">
                                <UiDropdownItem command="Profile" :aria-current="route.name === 'Profile' ? 'page' : undefined">我的主页</UiDropdownItem>
                                <UiDropdownItem v-if="studio" command="AgentModels" aria-label="模型设置">模型设置</UiDropdownItem>
                                <UiDropdownItem command="logout">退出登录</UiDropdownItem>
                            </div>
                        </template>
                    </UiDropdown>
                    <RouterLink v-else class="rail-utility" :to="{ name: 'Login' }" aria-label="登录或注册" title="登录 / 注册"
                        @click="closeMobilePanel">
                        <UiIcon><User /></UiIcon>
                        <span class="rail-utility-label">登录 / 注册</span>
                    </RouterLink>
                </div>
            </Teleport>
        </div>

        <button v-if="overlay && panelOpen" class="workspace-backdrop" type="button"
            tabindex="-1" :aria-label="compact ? '关闭更多菜单' : '关闭会话侧栏'" @click="closeMobilePanel"></button>

        <aside v-show="panelOpen && (compact || panelTitle)" id="workspace-section-nav" class="workspace-section-nav"
            :class="{ 'session-drawer': overlay && !compact }">
            <nav :aria-label="panelTitle || '更多菜单'" class="section-nav">
                <div class="section-heading">
                    <h2 class="section-title">{{ panelTitle || '更多菜单' }}</h2>
                    <RouterLink v-if="section === 'chat'" class="section-heading__action"
                        :class="{ 'is-current': inUserDiscovery }"
                        :to="{ name: 'UserSearch', query: inUserDiscovery ? route.query : undefined }"
                        aria-label="查找用户" title="查找用户"
                        @click="closeMobilePanel">
                        <UiIcon aria-hidden="true"><UserRoundPlus /></UiIcon>
                    </RouterLink>
                    <button v-else-if="studio && overlay" type="button" class="section-heading__action"
                        aria-label="关闭侧栏" title="关闭侧栏" @click="closeMobilePanel">
                        <UiIcon aria-hidden="true"><Close /></UiIcon>
                    </button>
                </div>
                <div id="workspace-menu-utilities"></div>
                <RouterLink v-if="section === 'articles'" class="section-link section-home-create"
                    :to="{ name: 'AgentStudio' }" @click="closeMobilePanel">
                    <UiIcon aria-hidden="true"><Sparkles /></UiIcon>
                    AI 共创
                </RouterLink>
                <ul v-if="menuLinks" class="section-links">
                    <li v-for="item in menuLinks" :key="item.route">
                        <RouterLink class="section-link" :to="{ name: item.route }"
                            active-class="" exact-active-class="is-current" @click="closeMobilePanel">
                            <span class="section-link-icon" aria-hidden="true">
                                <UiIcon><component :is="item.icon" /></UiIcon>
                            </span>
                            {{ item.label }}
                        </RouterLink>
                    </li>
                </ul>

                <template v-if="section === 'articles'">
                    <h3 id="workspace-board-title" class="section-board-title">文章分类</h3>
                    <ul class="section-links" aria-labelledby="workspace-board-title">
                        <li v-for="board in articleBoards" :key="board.slug">
                            <RouterLink class="section-link" :to="boardLocation(board)"
                                active-class="" exact-active-class="is-current" @click="closeMobilePanel">
                                <span class="section-link-icon" :data-tone="board.tone" aria-hidden="true">
                                    <UiIcon><component :is="boardIcons[board.slug] || Folder" /></UiIcon>
                                </span>
                                {{ board.title }}
                            </RouterLink>
                        </li>
                    </ul>
                </template>
                <div v-else-if="section === 'chat'" id="workspace-chat-conversations"></div>
                <div v-else-if="section === 'agent'" id="workspace-agent-sessions"></div>
            </nav>
        </aside>

        <UiOverlay v-model="searchOpen" title="搜索文章" width="min(440px, calc(100vw - 32px))" @closed="restoreSearchFocus">
            <ArticleSearchForm v-model="keyword" label="全站文章搜索" autofocus @search="search" />
        </UiOverlay>
    </div>
</template>

<script setup>
import AccountAvatar from '@/components/common/AccountAvatar.vue';
import ArticleSearchForm from '@/components/common/ArticleSearchForm.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import Close from '@lucide/vue/dist/esm/icons/x.mjs';
import {
    Bell, Box, MessageCircleMore as ChatDotRound, BookOpen as Collection, Compass, Files as DocumentCopy,
    PanelLeftOpen as Expand, PanelLeftClose as Fold, Folder, House, Menu, Monitor,
    Search, Sparkles, User, UserRoundPlus
} from '@/components/ui/icons.js';
import { articleBoards, boardLocation } from '@/views/article/_domain/boards.js';
import { getUnreadCount } from '@/views/chat/_domain/chat.js';
import { getUserBySelf } from '@/views/user/_domain/user.js';
import { API_CONFIG } from '@/config/index.js';
import { getAccessToken, logoutAndRevoke } from '@/utils/token.js';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';

const sections = [
    { id: 'articles', label: '首页', route: 'Home', icon: House, panel: '首页导航' },
    { id: 'chat', label: '聊天', route: 'Chat', icon: ChatDotRound, panel: '会话列表' },
    { id: 'agent', label: 'AI 共创', route: 'AgentStudio', icon: Sparkles, panel: 'AI 共创' }
];

const logoUrl = import.meta.env.BASE_URL + 'favicon.svg';
const boardIcons = { software: Monitor, everyday: Box, thinking: Compass };
const homeLinks = [
    { route: 'Home', label: '文章', icon: Collection },
    { route: 'Drafts', label: '我的草稿', icon: DocumentCopy },
    { route: 'Message', label: '我的消息', icon: Bell }
];

const props = defineProps({ canvasVisible: Boolean });
const route = useRoute();
const router = useRouter();
const section = computed(() => route.meta.section);
const studio = computed(() => route.name === 'AgentStudio');
const searchLabel = computed(() => studio.value ? '搜索工作区和对话' : '全站搜索');
const inUserDiscovery = computed(() => route.name === 'UserSearch' || route.name === 'ChatPublicProfile');
const menuLinks = computed(() => section.value === 'articles' ? homeLinks : null);
const panelTitle = computed(() => route.meta.hideSectionPanel ? null : sections.find(item => item.id === section.value)?.panel);
const compactQuery = window.matchMedia('(max-width: 820px)');
const compact = ref(compactQuery.matches);
const splitQuery = window.matchMedia('(max-width: 964px)');
const narrowSplit = ref(splitQuery.matches);
const overlay = computed(() => compact.value || (props.canvasVisible && narrowSplit.value));
const desktopOpen = ref(true);
const mobileOpen = ref(false);
const panelToggle = ref(null);
const panelOpen = computed(() => overlay.value ? mobileOpen.value : desktopOpen.value);
watch(overlay, () => { mobileOpen.value = false; });
const panelToggleLabel = computed(() => {
    if (compact.value) return panelOpen.value ? '收起更多菜单' : '展开更多菜单';
    return panelOpen.value ? '收起二级导航' : '展开二级导航';
});
const searchOpen = ref(false);
const searchButton = ref(null);
const keyword = ref('');
const signedIn = ref(Boolean(getAccessToken()));
const profile = ref(null);
const hasUnreadChat = ref(false);
let unreadRequest = 0;
watch([() => route.path, section], ([, current], [, previous]) => {
    const enteringSection = current !== previous;
    mobileOpen.value = compact.value && enteringSection && route.name === 'Chat';
    if (!compact.value && enteringSection && (current === 'chat' || current === 'agent')) desktopOpen.value = true;
}, { immediate: true });

async function refreshChatUnread() {
    const request = ++unreadRequest;
    if (!signedIn.value || !getAccessToken()) {
        hasUnreadChat.value = false;
        return;
    }
    try {
        const count = await getUnreadCount();
        if (request === unreadRequest) hasUnreadChat.value = count > 0;
    } catch {
        // Retain the last unread state until the next successful refresh.
    }
}

function refreshVisibleChatUnread() {
    if (!document.hidden) refreshChatUnread();
}

function resizeNavigation(event) {
    compact.value = event.matches;
    mobileOpen.value = false;
}

function resizeSplit(event) {
    narrowSplit.value = event.matches;
}

onMounted(async () => {
    compactQuery.addEventListener('change', resizeNavigation);
    splitQuery.addEventListener('change', resizeSplit);
    document.addEventListener('visibilitychange', refreshVisibleChatUnread);
    if (signedIn.value) {
        try {
            profile.value = await getUserBySelf();
        } catch {
            signedIn.value = Boolean(getAccessToken());
        }
    }
});

watch([signedIn, () => section.value === 'chat'], ([authenticated, inChat], _, onCleanup) => {
    refreshChatUnread();
    // The chat view already listens for messages while its section is open.
    if (!authenticated || inChat) return;
    const address = formatWsUrl(API_CONFIG.baseURL || '/');
    const socket = new SocketService(address + '/api/chat/ws', getAccessToken, { notifyOnReconnectFailure: false });
    socket.onOpen(refreshChatUnread);
    socket.on('CHAT', refreshChatUnread);
    socket.on('chat', refreshChatUnread);
    socket.connect();
    onCleanup(() => socket.close());
}, { immediate: true });

onBeforeUnmount(() => {
    unreadRequest++;
    compactQuery.removeEventListener('change', resizeNavigation);
    splitQuery.removeEventListener('change', resizeSplit);
    document.removeEventListener('visibilitychange', refreshVisibleChatUnread);
});

async function togglePanel() {
    if (!overlay.value) {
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
    if (!overlay.value || mobileOpen.value) return;
    mobileOpen.value = true;
    await nextTick();
    document.querySelector('#workspace-section-nav :is(a, button)')?.focus();
}

function closeMobilePanel() {
    if (!mobileOpen.value) return;
    mobileOpen.value = false;
    panelToggle.value?.focus();
}

defineExpose({ openMobilePanel, closeMobilePanel, refreshChatUnread, profile });

async function openSearch() {
    if (studio.value) {
        if (overlay.value) await openMobilePanel();
        else desktopOpen.value = true;
        await nextTick();
        document.querySelector('#workspace-agent-sessions input[type="search"]')?.focus({ preventScroll: true });
        return;
    }
    closeMobilePanel();
    searchOpen.value = true;
}

function restoreSearchFocus() {
    const target = compact.value ? panelToggle.value : searchButton.value;
    target?.focus({ preventScroll: true });
}

function search(value) {
    if (!value) return;
    searchOpen.value = false;
    router.push({ name: 'Home', query: { q: value } });
}

async function accountAction(command) {
    closeMobilePanel();
    if (command === 'logout') {
        await logoutAndRevoke();
        signedIn.value = false;
        await router.push({ name: 'Login' });
        return;
    }
    if (command === 'AgentModels') {
        await router.push({ name: command, query: { sessionId: route.params.sessionId || undefined } });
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
.rail-tab-icon { display: grid; place-items: center; }
.rail-tab-label, .rail-utility-label { display: none; }
.rail-link, .rail-utility { font-size: 20px; }
.rail-link { height: 46px; }
.rail-link .ui-icon { position: relative; }
.rail-unread-dot {
    position: absolute;
    inset: -2px -2px auto auto;
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--color-primary);
    box-shadow: 0 0 0 1px var(--workspace-rail-surface);
}
.rail-link.is-selected, .rail-account .rail-utility.is-selected { background: var(--workspace-selection); color: var(--color-primary-active); }
.rail-utility { height: 36px; }
.rail-bottom { margin-top: auto; }
.rail-account :deep(.ui-dropdown__trigger) { flex: 1; }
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

.section-nav { padding: 24px 14px; }
.studio-navigation .section-nav { padding: 19px 12px 18px 8px; }
.studio-navigation .section-heading { margin-bottom: 14px; }
.section-heading { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin: 0 8px 15px; }
.section-title { margin: 0; color: var(--text-color-regular); font-size: 15px; font-weight: 700; }
.section-heading__action {
    padding: 0;
    border: 0;
    background: transparent;
    cursor: pointer;
    display: inline-grid;
    flex-shrink: 0;
    place-items: center;
    width: 34px;
    height: 34px;
    border-radius: 7px;
    color: var(--text-color-regular);
    font-size: 18px;
    text-decoration: none;
}
.section-heading__action:hover, .section-heading__action.is-current {
    background: var(--workspace-selection);
    color: var(--color-primary-active);
}
.section-link {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 44px;
    padding: 6px 8px;
    color: var(--text-color-regular);
    border-radius: 10px;
    font-size: 14px;
    line-height: 1.35;
    text-decoration: none;
}
.section-link.is-current { background: var(--workspace-selection); color: var(--color-primary-active); font-weight: 650; }
.section-link .ui-icon { flex: 0 0 15px; font-size: 15px; text-align: center; color: var(--text-color-secondary); }
.section-home-create {
    justify-content: center;
    min-height: 42px;
    margin-bottom: 12px;
    background: var(--color-primary);
    color: var(--on-accent-color);
    font-weight: 650;
}
.section-home-create .ui-icon { color: inherit; }
.section-home-create:hover {
    background: color-mix(in srgb, var(--color-primary) 88%, #000);
    color: var(--on-accent-color);
}
.section-board-title {
    margin: 14px 0 5px;
    padding: 12px 8px 0;
    border-top: 1px solid color-mix(in srgb, var(--text-color-primary) 12%, transparent);
    color: var(--text-color-secondary);
    font-size: 12px;
    font-weight: 650;
}
.section-links {
    display: grid;
    gap: 3px;
    margin: 0;
    padding: 0;
    list-style: none;
}
.section-link-icon {
    --section-icon-color: var(--text-color-secondary);
    flex: 0 0 28px;
    height: 28px;
    display: grid;
    place-items: center;
    border-radius: 7px;
    background: color-mix(in srgb, var(--section-icon-color) 12%, var(--workspace-panel-surface));
    color: var(--section-icon-color);
}
.section-link-icon .ui-icon { color: inherit; }
.section-link-icon[data-tone='blue'] { --section-icon-color: #405e9c; }
.section-link-icon[data-tone='green'] { --section-icon-color: #3e6d56; }
.section-link-icon[data-tone='purple'] { --section-icon-color: #71508e; }
.section-link.is-current .section-link-icon {
    --section-icon-color: var(--color-primary-active);
    background: color-mix(in srgb, var(--color-primary) 17%, var(--bg-color-white));
}
.workspace-backdrop {
    position: fixed;
    inset: 0;
    border: 0;
    background: color-mix(in srgb, var(--text-color-primary) 19%, transparent);
}
.session-drawer {
    position: absolute;
    inset: 0 auto 0 100%;
    width: 256px;
    box-shadow: var(--box-shadow-hover);
}

.workspace-navigation :is(a, button):focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.workspace-navigation .section-home-create:focus-visible { outline-color: var(--on-accent-color); outline-offset: -4px; }

@media (max-width: 820px) {
    .workspace-navigation {
        position: fixed;
        inset: auto 0 var(--workspace-dock-bottom);
        justify-content: center;
        height: var(--workspace-dock-height);
        padding-inline: max(12px, env(safe-area-inset-left)) max(12px, env(safe-area-inset-right));
        pointer-events: none;
    }

    .workspace-rail, .workspace-section-nav, .workspace-backdrop {
        pointer-events: auto;
    }

    .workspace-rail {
        flex-direction: row;
        gap: 0;
        width: 100%;
        max-width: 480px;
        padding: 4px;
        border: 1px solid var(--border-color-base);
        border-radius: 999px;
        background: var(--bg-color-white);
        box-shadow: var(--box-shadow-hover);
    }

    .rail-brand { display: none; }
    .studio-navigation {
        padding-inline: env(safe-area-inset-left) env(safe-area-inset-right);
        padding-block-end: env(safe-area-inset-bottom);
        border-top: 1px solid var(--border-color-light);
        background: var(--workspace-panel-surface);
    }
    .studio-navigation .workspace-rail {
        max-width: none;
        border: 0;
        border-radius: 0;
        box-shadow: none;
        background: transparent;
    }
    .studio-navigation :is(.rail-link, .rail-panel-toggle) { border-radius: 8px; }
    .studio-navigation .rail-link.is-selected {
        background: transparent;
        color: var(--color-primary-active);
        font-weight: 600;
    }
    .studio-navigation .section-nav {
        padding: 14px max(14px, env(safe-area-inset-right)) 12px max(14px, env(safe-area-inset-left));
    }
    .rail-links {
        flex: 3 1 0;
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 0;
        min-width: 0;
    }

    .rail-panel-toggle { flex: 1 1 0; }
    .rail-link, .rail-panel-toggle {
        flex-direction: column;
        gap: 1px;
        height: 48px;
        border-radius: 999px;
    }

    .rail-tab-label {
        display: block;
        font-size: 11px;
        line-height: 14px;
        white-space: nowrap;
    }

    .rail-panel-toggle[aria-expanded="true"] {
        background: var(--workspace-selection);
        color: var(--color-primary-active);
    }

    .rail-tab-icon { height: 25px; }

    .workspace-section-nav {
        position: fixed;
        inset: auto 0 var(--workspace-bottom-inset);
        z-index: 1;
        width: 100%;
        max-height: min(70dvh, calc(100dvh - var(--workspace-bottom-inset) - env(safe-area-inset-top) - 12px));
        border-radius: 20px 20px 0 0;
        box-shadow: var(--box-shadow-base);
    }

    .section-nav { padding: 16px max(14px, env(safe-area-inset-right)) 12px max(14px, env(safe-area-inset-left)); }

    .rail-bottom {
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 8px;
        margin-bottom: 12px;
    }

    .rail-bottom .rail-utility {
        gap: 8px;
        height: 44px;
        background: var(--workspace-hover);
    }

    .rail-utility-label {
        display: inline;
        font-size: 13px;
        white-space: nowrap;
    }

}
</style>
