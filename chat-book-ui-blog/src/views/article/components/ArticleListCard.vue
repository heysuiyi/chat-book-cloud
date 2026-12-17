<template>
    <li class="article-row" :class="{ 'article-row--stretched-link': !titleLinkOnly }">
        <div class="article-summary">
            <component :is="heading" class="row-title">
                <RouterLink v-if="destination" :to="destination"
                    @click="$emit('open-article')" @auxclick.middle="$emit('open-article')">
                    {{ post.title || '无标题' }}
                </RouterLink>
                <template v-else>{{ post.title || '无标题' }}</template>
            </component>
            <p v-if="detailed && post.abstractText" class="row-description">{{ post.abstractText }}</p>
            <p v-if="recommendationReason" class="row-recommendation-reason">{{ recommendationReason }}</p>
            <template v-if="post.matchedTopics?.length">
                <p class="row-topic">
                    共同主题 · {{ post.matchedTopics.slice(0, 3).map(topic => topic.name).join('、') }}
                </p>
                <p v-if="post.matchedReaderTasks?.length" class="row-reader-task">
                    共同用途 · {{ post.matchedReaderTasks.slice(0, 2).map(task => task.name).join('、') }}
                </p>
            </template>
            <div class="row-meta">
                <slot name="meta">
                    <RouterLink v-if="postBoard" class="row-board"
                        :data-tone="postBoard.tone" :to="boardLocation(postBoard)">
                        {{ postBoard.title }}
                    </RouterLink>
                    <span v-if="post.userName" class="row-author">{{ post.userName }}</span>
                    <time v-if="date" :datetime="date">{{ dateLabel }}{{ date }}</time>
                    <template v-if="detailed">
                        <span v-if="post.collectCount != null">{{ post.collectCount }} 收藏</span>
                        <span v-if="post.praiseCount != null">{{ post.praiseCount }} 点赞</span>
                    </template>
                </slot>
            </div>
        </div>
        <div v-if="showViewCount || post.commentCount != null || $slots['stats-actions']" class="row-stats">
            <span v-if="showViewCount" :aria-label="post.viewCount + ' 次阅读'">
                <UiIcon><Eye /></UiIcon>{{ post.viewCount }}
            </span>
            <span v-if="post.commentCount != null" :aria-label="post.commentCount + ' 条评论'">
                <UiIcon><MessageCircleMore /></UiIcon>{{ post.commentCount }}
            </span>
            <slot name="stats-actions" />
        </div>
        <div v-if="$slots.actions" class="row-actions"><slot name="actions" /></div>
        <div class="row-media">
            <img v-if="cover" :key="cover" class="row-cover row-cover-image" :src="cover" alt=""
                width="120" height="75" loading="lazy" decoding="async"
                @error="$event.currentTarget.hidden = true" />
            <span class="row-cover row-cover--default" :data-cover="defaultCover" aria-hidden="true"></span>
            <a v-if="coverSource" class="row-cover-credit" :href="coverSource"
                target="_blank" rel="noopener noreferrer">哲风壁纸</a>
        </div>
    </li>
</template>

<script setup>
import { computed } from 'vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { Eye, MessageCircleMore } from '@/components/ui/icons.js';
import { boardForCategory, boardLocation } from '../_domain/boards.js';

const props = defineProps({
    post: { type: Object, required: true },
    to: [String, Object],
    recommendationId: String,
    recommendationReason: String,
    recommendationSurface: { type: String, default: 'home' },
    titleLinkOnly: Boolean,
    heading: { type: String, default: 'h2' },
    detailed: Boolean,
    hideViewCount: Boolean,
    timestamp: String,
    dateLabel: String,
});

defineEmits(['open-article']);

const defaultCovers = ['software', 'everyday', 'thinking', 'other'];
const destination = computed(() => props.to ?? (props.post.id != null
    ? {
        name: 'Article',
        params: { id: props.post.id },
        state: props.recommendationId ? {
            articleRecommendation: {
                batchId: props.recommendationId,
                articleId: String(props.post.id),
                surface: props.recommendationSurface
            }
        } : undefined
    }
    : null));
const showViewCount = computed(() => !props.hideViewCount && props.post.viewCount != null);
const postBoard = computed(() => boardForCategory(props.post.category));
const cover = computed(() => typeof props.post.cover === 'string' ? props.post.cover.trim() : '');
const coverSource = computed(() => {
    const id = cover.value.match(/(?:^|\/)editorial\/haowallpaper\/([a-f0-9]+)\.[a-z]+$/i)?.[1];
    return id ? 'https://haowallpaper.com/homeViewLook/' + id : '';
});
const defaultCover = computed(() => {
    const board = postBoard.value?.slug;
    return board && board !== 'other' ? board : defaultCovers[Number(props.post.id) % defaultCovers.length] ?? 'other';
});
const date = computed(() => (props.timestamp ?? props.post.createTime)?.slice(0, 10));
</script>

<style scoped>
[data-tone='blue'] { --board-color: #4f68ab; --board-ink: #354e8c; }
[data-tone='green'] { --board-color: #54806a; --board-ink: #385d4b; }
[data-tone='purple'] { --board-color: #8664a4; --board-ink: #694786; }
[data-tone='neutral'] { --board-color: #77808d; --board-ink: var(--text-color-regular); }

.article-row {
    position: relative;
    isolation: isolate;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
    padding: 16px 18px;
    border-radius: var(--border-radius-large);
    background: var(--bg-color-white);
    font-family: "Inter", "PingFang SC", "Microsoft YaHei", system-ui, sans-serif;
}

.article-row:hover, .article-row:focus-within { background: color-mix(in srgb, var(--color-primary) 4%, var(--bg-color-white)); }
.article-summary { min-width: 0; margin-inline-end: auto; }
.row-title { margin: 0 0 6px; font-size: 16px; line-height: 1.5; font-weight: 650; overflow-wrap: anywhere; }
.row-title a { color: inherit; text-decoration: none; }
.row-title a:hover { color: var(--color-primary-hover, var(--color-primary)); }
.article-row--stretched-link .row-title a::after {
    content: "";
    position: absolute;
    inset: 0;
    z-index: 1;
    border-radius: var(--border-radius-large);
}

.row-recommendation-reason, .row-topic, .row-reader-task {
    margin: 4px 0;
    font-size: 12px;
    color: var(--color-text-secondary);
    overflow-wrap: anywhere;
}

.row-meta, .row-stats, .row-stats span {
    display: flex;
    align-items: center;
    gap: 8px;
    color: var(--text-color-secondary);
    font-size: 12px;
}

.row-meta { flex-wrap: wrap; overflow-wrap: anywhere; }
.row-meta:empty { display: none; }
.row-board {
    position: relative;
    z-index: 2;
    padding: 2px 7px;
    border-radius: 5px;
    background: color-mix(in srgb, var(--board-color) 12%, var(--bg-color-white));
    color: var(--board-ink);
    font-weight: 600;
}
.row-board { text-decoration: none; overflow-wrap: anywhere; }
.row-board:hover { text-decoration: underline; }
.row-author { overflow-wrap: anywhere; }
.row-stats {
    --row-stat-icon-size: 14px;
    flex-shrink: 0;
    gap: 14px;
    font-variant-numeric: tabular-nums;
}
.row-stats span { gap: 5px; }
.row-stats .ui-icon { font-size: var(--row-stat-icon-size); }
.row-stats :slotted(.row-stats-button) {
    position: relative;
    z-index: 2;
    width: 28px;
    min-height: 28px;
    margin-inline: -7px;
    padding: 0;
    color: inherit;
    font-size: var(--row-stat-icon-size);
}
.row-media { position: relative; flex: none; width: 120px; }
.row-cover {
    display: block;
    width: 100%;
    height: auto;
    aspect-ratio: 8 / 5;
    border-radius: 8px;
    background: var(--bg-color-secondary);
    object-fit: cover;
}
.row-cover--default {
    background-image: url('@/assets/home/article-cover-atlas.jpg');
    background-repeat: no-repeat;
    /* Center-crop the 2:1 illustrations into the 8:5 thumbnail. */
    background-size: 250% 200%;
    background-position: 8.333% 0;
}
.row-cover--default[data-cover='everyday'] { background-position: 91.667% 0; }
.row-cover--default[data-cover='thinking'] { background-position: 8.333% 100%; }
.row-cover--default[data-cover='other'] { background-position: 91.667% 100%; }
.row-cover-image[hidden],
.row-cover-image:not([hidden]) + .row-cover--default,
.row-cover-image[hidden] ~ .row-cover-credit { display: none; }
.row-cover-credit {
    position: absolute;
    z-index: 2;
    inset-inline-end: 3px;
    inset-block-end: 3px;
    padding: 1px 4px;
    border-radius: 3px;
    background: #000b;
    color: #fff;
    font-size: 10px;
    line-height: 1.4;
    text-decoration: none;
}
.row-cover-credit:hover, .row-cover-credit:focus-visible { text-decoration: underline; }

.row-description {
    display: -webkit-box;
    margin: 0 0 6px;
    overflow: hidden;
    overflow-wrap: anywhere;
    color: var(--text-color-secondary);
    font-size: var(--font-size-small);
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
}

.row-actions { z-index: 2; display: flex; align-items: center; gap: 6px; flex: none; }
.row-actions :slotted(a) { display: block; }
.row-actions :slotted(.ui-button + .ui-button) { margin-inline-start: 0; }

.row-board:focus-visible {
    outline: var(--focus-ring-width) solid var(--color-primary);
    outline-offset: 2px;
}

.article-row:not(.article-row--stretched-link) .row-title a:focus-visible {
    outline: var(--focus-ring-width) solid var(--color-primary);
    outline-offset: 2px;
    border-radius: 3px;
}
.article-row--stretched-link .row-title a:focus-visible { outline: none; }
.article-row--stretched-link .row-title a:focus-visible::after {
    outline: var(--focus-ring-width) solid var(--color-primary);
    outline-offset: calc(-1 * var(--focus-ring-width));
}

@container (max-width: 620px) {
    .article-row {
        display: grid;
        grid-template-columns: minmax(0, 1fr) auto;
        gap: 6px 12px;
        padding: 12px;
    }
    .article-summary { grid-area: 1 / 1; margin: 0; }
    .row-media { grid-area: 1 / 2; width: clamp(64px, 20cqi, 96px); }
    .row-cover { border-radius: 6px; }
    .row-stats { grid-area: 2 / 1; flex-wrap: wrap; gap: 4px 10px; }
    .row-actions { grid-area: 2 / 2; justify-self: end; }
}
</style>
