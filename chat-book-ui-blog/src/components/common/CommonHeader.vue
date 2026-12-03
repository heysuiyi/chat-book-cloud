<template>
    <nav class="ui-menu ui-menu--horizontal" aria-label="主导航">
        <div class="logo" @click="router.push('/')">
            <img :src="logoUrl" alt="Logo">
        </div>

        <div class="nav-links" v-if="!isMobile">
            <template v-for="(item, index) in menusLife" :key="index">
                <RouterLink class="ui-menu-item" :to="item.url">
                    <span>{{ item.name }}</span>
                </RouterLink>
            </template>
        </div>

        <div class="search-container" v-if="showSearch && !isMobile">
            <div class="search-bar c-search-shell" @keyup.enter="handleSearch">
                <input class="c-search-shell__input" type="text" v-model="keyValue" placeholder="搜索..." />
                <button class="c-search-shell__button" @click="handleSearch">搜索</button>
            </div>
        </div>
        <div class="flex-spacer" v-else-if="!isMobile"></div>
        <div class="flex-spacer" v-if="isMobile"></div>

        <div class="right-actions">
            <!-- Mobile Search Icon -->
            <div class="mobile-search-trigger c-icon-trigger" v-if="isMobile && showSearch" @click="showMobileSearch = !showMobileSearch">
                <UiIcon :size="20"><Search /></UiIcon>
            </div>

            <div class="user-info" v-if="user.id && !isMobile">
                <UiDropdown>
                    <button type="button" class="user-avatar-trigger" aria-label="账户菜单">
                        <UiAvatar class="user-avatar" :size="36" :src="user.photo"></UiAvatar>
                    </button>
                    <template #dropdown>
                        <div class="dropdown-content c-dropdown-panel">
                            <UserCard :user="user" />
                            <UiDropdownItem class="centered-item" @click="router.push('/profile')">
                                个人信息
                            </UiDropdownItem>
                            <UiDropdownItem @click="handleCommand('logout')">
                                退出登录
                            </UiDropdownItem>
                        </div>
                    </template>
                </UiDropdown>
            </div>
            <div class="user-info" v-else-if="!isMobile && !user.id">
                <UiButton type="primary" link @click="router.push('/login')">登录 / 注册</UiButton>
            </div>

            <div class="nav-links right-nav" v-if="!isMobile">
                <template v-for="(item, index) in menusRight" :key="index">
                    <RouterLink class="ui-menu-item" :to="item.url">
                        <span>{{ item.name }}</span>
                    </RouterLink>
                </template>
            </div>

            <div class="action-btn" v-if="!isMobile">
                <UiButton type="primary" @click="router.push('/text')"><UiIcon><Plus /></UiIcon>创作</UiButton>
            </div>

            <!-- Mobile Hamburger Icon -->
            <div class="mobile-menu-trigger c-icon-trigger" v-if="isMobile" @click="showMobileMenu = true">
                <UiIcon :size="24"><Menu /></UiIcon>
            </div>
        </div>

        <!-- Mobile Search Dropdown -->
        <transition name="fade">
            <div class="mobile-search-bar" v-if="isMobile && showMobileSearch">
                <input type="text" v-model="keyValue" placeholder="搜索..." @keyup.enter="handleSearchMobile" />
                <UiButton type="primary" size="small" @click="handleSearchMobile">搜索</UiButton>
            </div>
        </transition>

        <!-- Mobile Drawer Menu -->
        <UiOverlay
            v-if="isMobile"
            v-model="showMobileMenu"
            title="导航菜单"
            direction="ltr"
            size="260px"
            class="mobile-nav-drawer"

        >
            <nav class="ui-menu ui-menu--vertical" aria-label="主导航">
                <div v-if="user.id" class="c-drawer-user-profile">
                    <UiAvatar :size="40" :src="user.photo"></UiAvatar>
                    <div class="c-drawer-user-info">
                        <span class="c-drawer-username">{{ user.name || user.username || '用户' }}</span>
                        <span class="c-drawer-welcome">欢迎回来</span>
                    </div>
                </div>

                <template v-for="(item, index) in menusLife" :key="'life-'+index">
                    <RouterLink class="ui-menu-item" :to="item.url" @click="showMobileMenu = false">
                        <UiIcon class="mobile-menu-item-icon"><component :is="item.icon" /></UiIcon>
                        <span>{{ item.name }}</span>
                    </RouterLink>
                </template>
                
                <hr class="ui-divider" v-if="user.id" style="margin: 12px 0;" />
                
                <template v-if="user.id" v-for="(item, index) in menusRight" :key="'right-'+index">
                    <RouterLink class="ui-menu-item" :to="item.url" @click="showMobileMenu = false">
                        <UiIcon class="mobile-menu-item-icon"><component :is="item.icon" /></UiIcon>
                        <span>{{ item.name }}</span>
                    </RouterLink>
                </template>

                <RouterLink class="ui-menu-item" v-if="user.id" to="/text" @click="showMobileMenu = false">
                    <UiIcon class="mobile-menu-item-icon"><Edit /></UiIcon>
                    <span>创作中心</span>
                </RouterLink>
                <RouterLink class="ui-menu-item" v-if="!user.id" to="/login" @click="showMobileMenu = false">
                    <UiIcon class="mobile-menu-item-icon"><User /></UiIcon>
                    <span>登录 / 注册</span>
                </RouterLink>
                <RouterLink class="ui-menu-item" v-if="user.id" to="/profile" @click="showMobileMenu = false">
                    <UiIcon class="mobile-menu-item-icon"><User /></UiIcon>
                    <span>个人信息</span>
                </RouterLink>
            </nav>
        </UiOverlay>
    </nav>
</template>

<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { markRaw, onMounted, onUnmounted, reactive, ref } from "vue";
import { House as HomeFilled, Monitor, Send as Promotion, BookOpenText as Reading, Network as Connection, Tag as PriceTag, MessageCircleMore as ChatDotRound, Bell, Clock, Pencil as Edit, Menu, Search, User, Plus } from '@/components/ui/icons.js';
import router from "@/router/index.js";
import UserCard from "@/views/user/components/UserCard.vue";
import { getUserBySelf } from "@/views/user/_domain/user.js";
import { logoutAndRevoke } from "@/utils/token.js";
import logoUrl from "@/assets/logo.svg";

const props = defineProps({
    showSearch: {
        type: Boolean,
        default: true
    }
});

const keyValue = ref('')

const handleSearch = async () => {
    const key = keyValue.value
    await router.push({ name: 'List', params: { keyValue: key } })
};

const handleSearchMobile = async () => {
    if (keyValue.value) {
        showMobileSearch.value = false;
        await handleSearch();
    }
};

const handleCommand = async (command) => {
    switch (command) {
        case 'logout':
            console.log('退出登录');
            await logoutAndRevoke();
            router.push('/login');
            break;
        case 'user':
            console.log('查看个人资料');
            router.push('/chat')
            break;
        default:
            break;
    }
};

// 左侧导航 - 用户找内容的路径
const menusLife = reactive([
    { url: '/', name: '首页', icon: markRaw(HomeFilled) },
    { url: '/learn', name: '学习', icon: markRaw(Reading) },
    { url: '/practice', name: '实战', icon: markRaw(Connection) },
    { url: '/tags', name: '标签', icon: markRaw(PriceTag) },
]);

// 右侧导航 - 功能入口
const menusRight = reactive([
    { url: '/chat', name: '聊天', icon: markRaw(ChatDotRound) },
    { url: '/message', name: '消息', icon: markRaw(Bell) },
    { url: '/history', name: '历史', icon: markRaw(Clock) },
    { url: '/creative', name: '创作中心', icon: markRaw(Edit) },
]);

const user = ref({})
const userRequest = async () => {
    const token = localStorage.getItem('token');
    if (!token) return;

    const params = await getUserBySelf()
    if (params) {
        user.value = params
        localStorage.setItem('avatar', user.value.photo)
    }
}

const isMobile = ref(false);
const showMobileMenu = ref(false);
const showMobileSearch = ref(false);

const checkViewport = () => {
    isMobile.value = window.innerWidth <= 768;
    if (!isMobile.value) {
        showMobileMenu.value = false;
        showMobileSearch.value = false;
    }
};

onMounted(() => {
    userRequest();
    checkViewport();
    window.addEventListener('resize', checkViewport);
})

onUnmounted(() => {
    window.removeEventListener('resize', checkViewport);
})
</script>

<style scoped>
.ui-menu--horizontal {

    border-bottom: 1px solid var(--app-header-border);
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 0 40px;
    background: var(--app-header-bg);
    backdrop-filter: var(--blur-base);
    -webkit-backdrop-filter: var(--blur-base);
    position: sticky;
    top: 0;
    z-index: 2000;
    transition: var(--transition-base);
}

.ui-menu--horizontal:hover {
    background: var(--app-header-bg-hover);
}

.logo {
    margin-right: 20px;
    cursor: pointer;
    display: flex;
    align-items: center;
}

.logo img {
    height: 40px;
}

.nav-links {
    display: flex;
    flex-wrap: nowrap;
}

.search-container {
    flex: 1;
    display: flex;
    justify-content: center;
    margin: 0 20px;
}

.flex-spacer {
    flex: 1;
}

.search-bar {
    max-width: 480px;
    --search-shell-bg: var(--app-search-bg);
    --search-shell-focus-bg: var(--app-search-bg-focus);
    --search-shell-focus-ring: 0 0 0 4px var(--app-search-ring);
}

.right-actions {
    display: flex;
    align-items: center;
    gap: 16px;
}

.user-avatar-trigger {
    cursor: pointer;
    display: flex;
    align-items: center;
}

.dropdown-content {
    width: 260px;
}

.action-btn {
    margin-left: 10px;
}

.mobile-search-bar {
    position: absolute;
    top: var(--header-height, 60px);
    left: 0;
    right: 0;
    padding: 12px 20px;
    background: var(--app-header-bg);
    border-bottom: 1px solid var(--border-color-light);
    display: flex;
    gap: 12px;
    box-shadow: 0 4px 12px rgba(0,0,0,0.05);
    z-index: 1000;
}

.mobile-search-bar input {
    flex: 1;
    border: 1px solid var(--border-color-base);
    border-radius: 20px;
    padding: 0 16px;
    height: 36px;
    outline: none;
    font-size: 14px;
}

.mobile-search-bar input:focus {
    border-color: var(--color-primary);
}

.mobile-menu-item-icon {
    margin-right: 12px;
}

.fade-enter-active, .fade-leave-active {
    transition: opacity 0.2s, transform 0.2s;
}
.fade-enter-from, .fade-leave-to {
    opacity: 0;
    transform: translateY(-10px);
}

/* Responsive Design */
@media (max-width: 1024px) {
    .nav-links {
        display: none;
    }

    .search-container {
        margin: 0 10px;
    }
}

@media (max-width: 768px) {
    .ui-menu--horizontal {
        padding: 0 16px;
    }

    .search-container {
        display: none;
    }

    .right-actions .nav-links,
    .right-actions .action-btn,
    .right-actions .user-info {
        display: none;
    }
}
</style>
