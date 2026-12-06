<template>
    <UiOverlay v-model="open" title="社交关系" width="520px" destroy-on-close @closed="keyword = ''">
        <UiTabs v-model="active" :tabs="tabs" class="follow-dialog">
            <template v-for="tab in tabs" :key="tab.name" #[tab.name]>
                <template v-if="active === tab.name">
                    <UiInput v-model="keyword" class="follow-dialog__search" clearable maxlength="80"
                        placeholder="搜索用户名或用户 ID" aria-label="搜索用户名或用户 ID">
                        <template #prefix><Search /></template>
                    </UiInput>

                    <p v-if="actionError" class="follow-dialog__error" role="alert">{{ actionError }}</p>
                    <ul v-if="items.length" class="follow-dialog__list" :aria-label="tab.label">
                        <li v-for="person in items" :key="person.userId" class="follow-dialog__row">
                            <RouterLink class="follow-dialog__person" :to="{ name: 'PublicProfile', params: { userId: person.userId } }"
                                @click="open = false">
                                <UiAvatar :size="40" :src="person.photo" aria-hidden="true">{{ person.username?.slice(0, 1) }}</UiAvatar>
                                <span class="follow-dialog__identity">
                                    <strong>{{ person.username || `用户 ${person.userId}` }}</strong>
                                    <span v-if="person.profile">{{ person.profile }}</span>
                                </span>
                            </RouterLink>
                            <UiButton :type="person.following ? undefined : 'primary'" size="small"
                                :loading="pendingUser === person.userId" :disabled="pendingUser !== null"
                                :aria-label="`${person.following ? '取消关注' : '关注'} ${person.username || person.userId}`"
                                @click="toggleFollow(person)">
                                {{ person.following ? '取消关注' : '回关' }}
                            </UiButton>
                        </li>
                    </ul>

                    <UiRequestState v-if="loading" state="loading" message="正在加载…" />
                    <UiRequestState v-else-if="failed" state="error" message="列表加载失败" @retry="loadPage" />
                    <UiRequestState v-else-if="!items.length" :message="emptyMessage" />
                    <UiButton v-else-if="nextCursor !== null" class="follow-dialog__more" @click="loadPage">加载更多</UiButton>
                </template>
            </template>
        </UiTabs>
    </UiOverlay>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import UiTabs from '@/components/ui/UiTabs.vue';
import { Search } from '@/components/ui/icons.js';
import { followUser, getFollowPage, unfollowUser } from '../_domain/user.js';

const open = defineModel({ type: Boolean, default: false });
const active = defineModel('active', { type: String, default: 'following' });
const props = defineProps({ fansCount: Number, followCount: Number });
const emit = defineEmits(['changed']);
const keyword = ref('');
const searchTerm = computed(() => keyword.value.trim());
const tabs = computed(() => [
    { name: 'following', label: props.followCount == null ? '关注' : `关注 (${props.followCount})` },
    { name: 'fans', label: props.fansCount == null ? '粉丝' : `粉丝 (${props.fansCount})` }
]);
const emptyMessage = computed(() => {
    if (searchTerm.value) return '未找到匹配的用户';
    return active.value === 'fans' ? '暂无粉丝' : '还没有关注任何人';
});

const items = ref([]);
const nextCursor = ref(null);
const loading = ref(false);
const failed = ref(false);
const pendingUser = ref(null);
const actionError = ref('');
let revision = 0;

function resetList() {
    revision++;
    items.value = [];
    nextCursor.value = null;
    failed.value = false;
    loading.value = false;
}

async function loadPage() {
    if (!open.value || loading.value) return;
    const request = revision;
    loading.value = true;
    failed.value = false;
    try {
        const result = await getFollowPage(active.value === 'fans', searchTerm.value, nextCursor.value);
        if (request !== revision) return;
        items.value = [...items.value, ...result.items];
        nextCursor.value = result.nextCursor ?? null;
    } catch {
        if (request === revision) failed.value = true;
    } finally {
        if (request === revision) loading.value = false;
    }
}

watch([open, active, searchTerm], ([visible, list, term], [wasVisible, previousList, previousTerm], onCleanup) => {
    resetList();
    actionError.value = '';
    if (!visible) return;

    if (wasVisible && list === previousList && term !== previousTerm) {
        const request = revision;
        loading.value = true;
        const timer = setTimeout(() => {
            if (request !== revision) return;
            loading.value = false;
            loadPage();
        }, 240);
        onCleanup(() => clearTimeout(timer));
    } else {
        loadPage();
    }
}, { immediate: true });

async function toggleFollow(person) {
    if (pendingUser.value !== null) return;
    pendingUser.value = person.userId;
    actionError.value = '';
    try {
        const update = person.following ? unfollowUser : followUser;
        await update(person.userId);
        emit('changed');
        if (open.value) {
            resetList();
            await loadPage();
        }
    } catch {
        if (open.value) actionError.value = '关注状态更新失败，请重试';
    } finally {
        pendingUser.value = null;
    }
}

onBeforeUnmount(() => { revision++; });
</script>

<style scoped>
.follow-dialog {
    --follow-row-surface: color-mix(in srgb, var(--text-color-primary) 4%, var(--bg-color-white));
    --follow-row-hover: color-mix(in srgb, var(--color-primary) 8%, var(--bg-color-white));
}

.follow-dialog__search { margin-bottom: 12px; }
.follow-dialog__list { display: grid; gap: 4px; margin: 0; padding: 0; list-style: none; }

.follow-dialog__row {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 8px;
    min-height: 60px;
    padding: 8px;
    border-radius: 8px;
    background: var(--follow-row-surface);
}

.follow-dialog__row:is(:hover, :focus-within) { background: var(--follow-row-hover); }

.follow-dialog__person {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr);
    align-items: center;
    gap: 10px;
    min-width: 0;
    color: inherit;
    text-decoration: none;
    border-radius: 4px;
}

.follow-dialog__person:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }
.follow-dialog__identity { display: grid; gap: 2px; min-width: 0; }
.follow-dialog__identity > * { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.follow-dialog__identity > span { color: var(--text-color-secondary); font-size: 12px; }
.follow-dialog__more { display: block; margin: 10px auto 0; }
.follow-dialog__error { margin: 0 0 8px; color: var(--color-danger); }
.follow-dialog :deep(.ui-request-state) { min-height: 72px; padding: 12px; background: var(--follow-row-surface); }
</style>
