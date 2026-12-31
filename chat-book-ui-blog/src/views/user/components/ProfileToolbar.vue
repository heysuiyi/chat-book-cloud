<template>
    <div class="profile-tools">
        <form class="profile-tools__search" role="search" aria-label="搜索用户" @submit.prevent="search">
            <button type="submit" aria-label="查找用户"><Search aria-hidden="true" /></button>
            <input v-model="keyword" type="search" maxlength="64" placeholder="搜索用户" aria-label="用户名或用户 ID" />
        </form>
        <div class="profile-tools__actions">
            <button type="button" aria-label="编辑资料" title="编辑资料" aria-haspopup="dialog" @click="$emit('edit')">
                <Pencil aria-hidden="true" /><span>编辑</span>
            </button>
            <template v-if="publicProfile">
                <RouterLink :to="publicProfile" target="_blank" rel="noopener noreferrer"
                    aria-label="查看公开主页" title="在新标签页查看公开主页">
                    <Globe aria-hidden="true" /><span>公开主页</span>
                </RouterLink>
                <button type="button" aria-label="分享公开主页" title="分享公开主页" aria-haspopup="dialog" @click="sharing = true">
                    <Share aria-hidden="true" /><span>分享</span>
                </button>
            </template>
        </div>
        <UiOverlay v-model="sharing" title="分享公开主页" width="420px" destroy-on-close @closed="copyState = ''">
            <p class="share-note">访客可以查看你的公开资料和已发布的文章。</p>
            <div class="share-link ui-confirm-actions">
                <input ref="linkField" aria-label="公开主页链接" :value="publicUrl" readonly @focus="$event.target.select()" />
                <UiButton type="primary" @click="copyLink">{{ copyState === 'copied' ? '已复制' : '复制链接' }}</UiButton>
            </div>
            <p role="status" class="share-note">{{ copyState === 'manual' ? '请手动复制已选中的链接。' : '' }}</p>
        </UiOverlay>
    </div>
</template>

<script setup>
import { computed, ref } from 'vue';
import { useRouter } from 'vue-router';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiButton from '@/components/ui/UiButton.vue';
import { Globe, Pencil, Search, Share } from '@/components/ui/icons.js';

const props = defineProps({ userId: [Number, String] });
defineEmits(['edit']);
const router = useRouter();
const keyword = ref('');
const sharing = ref(false);
const linkField = ref(null);
const copyState = ref('');
const publicProfile = computed(() => props.userId ? { name: 'PublicProfile', params: { userId: props.userId } } : null);
const publicUrl = computed(() => publicProfile.value
    ? new URL(router.resolve(publicProfile.value).href, window.location.origin).href : '');

function search() {
    router.push({ name: 'UserSearch', query: { q: keyword.value.trim() || undefined } });
}

async function copyLink() {
    try {
        await navigator.clipboard.writeText(publicUrl.value);
        copyState.value = 'copied';
    } catch {
        linkField.value?.focus();
        linkField.value?.select();
        copyState.value = 'manual';
    }
}
</script>

<style scoped>
.profile-tools, .profile-tools__actions, .profile-tools__search, .profile-tools :is(button, a), .share-link {
    display: flex;
    align-items: center;
}
.profile-tools { justify-content: space-between; gap: 10px; padding: 12px clamp(14px, 2vw, 32px); font-size: 14px; }
.profile-tools__search {
    flex: 0 1 252px;
    min-width: 0;
    height: 36px;
    border: 1px solid var(--profile-line);
    border-radius: 24px;
    padding-inline-end: 12px;
    color: var(--text-color-secondary);
}
.profile-tools__search:focus-within { border-color: var(--text-color-secondary); }
.profile-tools :is(button, a), .profile-tools input {
    font: inherit;
    color: inherit;
    text-decoration: none;
    background: transparent;
    border: 0;
}
.profile-tools :is(button, a) { gap: 6px; justify-content: center; border-radius: 10px; padding: 9px; min-height: 36px; }
.profile-tools :is(button, a):hover { background: var(--profile-subtle); }
.profile-tools svg { width: 16px; height: 16px; }
.profile-tools__search button { border-radius: 50%; }
.profile-tools input { min-width: 0; width: 100%; outline: none; color: var(--text-color-primary); }
.profile-tools input::placeholder { color: var(--text-color-secondary); }
.profile-tools__actions { flex: none; gap: 4px; }
.share-note { color: var(--text-color-secondary); font-size: 14px; }
.share-link { margin-top: 14px; }
.share-link input { min-width: 0; flex: 1; border: 1px solid var(--border-color-base); color: inherit; background: transparent; border-radius: 8px; padding: 10px; }
.share-note:not(:empty):last-child { margin-top: 8px; }
@media (max-width: 560px) {
    .profile-tools__actions span { display: none; }
    .profile-tools__actions svg { width: 18px; height: 18px; }
}
</style>
