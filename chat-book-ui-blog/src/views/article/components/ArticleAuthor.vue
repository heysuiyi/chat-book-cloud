<template>
    <div class="article-header-meta">
        <div ref="strip" class="author-strip" @focusout="handleFocusOut">
            <button v-if="article.userId" type="button" class="author-trigger author-avatar"
                :aria-label="`${authorName}的资料`" v-bind="triggerAttributes"
                @pointerenter="startPreview" @pointerleave="endPreview" @click="toggleCard">
                <UiAvatar :size="36" :src="article.authorAvatar" aria-hidden="true">{{ authorInitial }}</UiAvatar>
            </button>
            <UiAvatar v-else :size="36" :src="article.authorAvatar" class="author-avatar">{{ authorInitial }}</UiAvatar>
            <div class="author-copy">
                <button v-if="article.userId" type="button" class="author-trigger author-name"
                    v-bind="triggerAttributes"
                    @pointerenter="startPreview" @pointerleave="endPreview" @click="toggleCard">
                    {{ authorName }}
                </button>
                <span v-else class="author-name">{{ authorName }}</span>
                <div class="article-meta">
                    <time v-if="article.createTime">{{ article.createTime }}</time>
                    <span v-if="article.viewCount != null">阅读 {{ article.viewCount }}</span>
                </div>
            </div>

            <section v-if="isOpen" :id="cardId" ref="card" class="author-preview" :aria-labelledby="nameId"
                @pointerenter="clearPreviewTimer" @pointerleave="endPreview">
                <div class="author-preview__identity">
                    <UiAvatar :size="44" :src="profile?.photo || article.authorAvatar" aria-hidden="true">
                        {{ (profile?.username || authorName).slice(0, 1) }}
                    </UiAvatar>
                    <strong :id="nameId">{{ profile?.username || authorName }}</strong>
                </div>
                <p class="author-preview__bio" role="status">{{ bio }}</p>
                <div class="author-preview__footer">
                    <RouterLink class="author-preview__link"
                        :to="{ name: 'PublicProfile', params: { userId: article.userId } }" @click="closeCard">
                        查看主页 <ArrowRight :size="14" aria-hidden="true" />
                    </RouterLink>
                </div>
            </section>
        </div>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue';
import { RouterLink } from 'vue-router';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import { ArrowRight } from '@/components/ui/icons.js';
import { getPublicProfile } from '@/views/user/_domain/user.js';

const props = defineProps({ article: { type: Object, required: true } });
const strip = ref(null);
const card = ref(null);
const isOpen = ref(false);
const profile = ref(null);
const loading = ref(false);
const failed = ref(false);
const cardId = useId();
const nameId = `${cardId}-name`;
let pinned = false;
let previewTimer;
let lastTrigger;

const authorName = computed(() => props.article.userName || '作者');
const authorInitial = computed(() => authorName.value.slice(0, 1));
const triggerAttributes = computed(() => ({
    'aria-expanded': isOpen.value,
    'aria-controls': isOpen.value ? cardId : undefined
}));
const bio = computed(() => {
    if (loading.value) return '正在加载简介…';
    if (failed.value) return '简介暂时无法加载';
    return profile.value?.profile?.trim() || '暂无个人简介';
});

watch(isOpen, async (open) => {
    if (!open || profile.value || loading.value) return;
    loading.value = true;
    failed.value = false;
    try {
        profile.value = await getPublicProfile(props.article.userId);
    } catch {
        failed.value = true;
    } finally {
        loading.value = false;
    }
});

function clearPreviewTimer() {
    clearTimeout(previewTimer);
}

function startPreview(event) {
    if (event.pointerType !== 'mouse') return;
    clearPreviewTimer();
    if (isOpen.value) return;
    lastTrigger = event.currentTarget;
    previewTimer = setTimeout(() => { isOpen.value = true; }, 160);
}

function endPreview(event) {
    if (event.pointerType !== 'mouse') return;
    clearPreviewTimer();
    if (pinned || card.value?.contains(document.activeElement)) return;
    previewTimer = setTimeout(closeCard, 200);
}

function toggleCard(event) {
    clearPreviewTimer();
    lastTrigger = event.currentTarget;
    if (pinned) {
        closeCard();
        return;
    }
    pinned = true;
    isOpen.value = true;
}

function closeCard() {
    clearPreviewTimer();
    pinned = false;
    isOpen.value = false;
}

function handleFocusOut(event) {
    if (card.value?.contains(event.relatedTarget)) clearPreviewTimer();
    if (!strip.value.contains(event.relatedTarget)) closeCard();
}

function dismissOutside(event) {
    if (!strip.value.contains(event.target)) closeCard();
}

function dismissWithEscape(event) {
    if (event.key !== 'Escape' || !isOpen.value) return;
    if (card.value?.contains(document.activeElement)) lastTrigger?.focus();
    closeCard();
}

onMounted(() => {
    document.addEventListener('pointerdown', dismissOutside);
    document.addEventListener('keydown', dismissWithEscape);
});
onBeforeUnmount(() => {
    clearPreviewTimer();
    document.removeEventListener('pointerdown', dismissOutside);
    document.removeEventListener('keydown', dismissWithEscape);
});
</script>

<style scoped>
.author-strip {
    position: relative;
}

.author-trigger {
    display: inline-flex;
    justify-self: start;
    max-width: 100%;
    padding: 0;
    border: 0;
    background: transparent;
    font-family: inherit;
    line-height: inherit;
    text-align: start;
    cursor: pointer;
}

.author-trigger.author-avatar {
    border-radius: 50%;
}

.author-trigger.author-name {
    display: block;
    border-radius: 3px;
}

.author-trigger.author-name:is(:hover, [aria-expanded="true"]) {
    color: var(--color-primary);
    text-decoration: underline;
    text-underline-offset: 3px;
}

.author-trigger.author-avatar:is(:hover, [aria-expanded="true"]) {
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--color-primary) 24%, transparent);
}

.author-trigger:focus-visible,
.author-preview__link:focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: 3px;
}

.author-preview {
    position: absolute;
    z-index: var(--z-index-popover);
    inset-block-start: calc(100% + 8px);
    inset-inline-start: 0;
    box-sizing: border-box;
    width: min(19rem, 100%);
    padding: 14px 16px 12px;
    border: 1px solid var(--border-color-base);
    border-radius: var(--border-radius-large);
    background: var(--bg-color-white);
    color: var(--text-color-primary);
    box-shadow: var(--box-shadow-hover);
    overflow-wrap: anywhere;
}

.author-preview::before {
    position: absolute;
    inset: -9px 0 auto;
    height: 9px;
    content: "";
}

.author-preview__identity {
    display: flex;
    align-items: center;
    gap: 10px;
    font-size: 0.95rem;
}

.author-preview__bio {
    max-block-size: 7em;
    overflow: auto;
    margin: 10px 0 12px;
    color: var(--text-color-secondary);
    font-size: 0.85rem;
    line-height: 1.55;
    white-space: pre-line;
}

.author-preview__footer {
    display: flex;
    justify-content: flex-end;
    padding-block-start: 10px;
    border-block-start: 1px solid var(--border-color-base);
}

.author-preview__link {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 4px 8px;
    border-radius: var(--border-radius-base);
    background: color-mix(in srgb, var(--color-primary) 9%, transparent);
    color: var(--color-primary);
    font-size: 0.8rem;
    font-weight: 600;
    text-decoration: none;
}

.author-preview__link:hover {
    background: color-mix(in srgb, var(--color-primary) 15%, transparent);
}
</style>
