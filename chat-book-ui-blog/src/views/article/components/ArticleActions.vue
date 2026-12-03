<template>
    <div class="article-actions" role="group" aria-label="阅读操作">
        <div class="article-actions__buttons">
            <button v-for="action in actions" :key="action.event" type="button" class="article-action"
                :aria-pressed="action.pressed" :aria-expanded="action.expanded" :disabled="action.disabled"
                @click="$emit(action.event)">
                <component :is="action.icon" aria-hidden="true" />
                <span>{{ action.label }}</span>
            </button>
        </div>
        <div class="article-actions__progress" role="progressbar" aria-label="阅读进度"
            :aria-valuenow="readingProgress">
            <span :style="{ width: readingProgress + '%' }"></span>
        </div>
    </div>
</template>

<script setup>
import { computed } from 'vue';
import { MessageCircle as ChatLineRound, List, MousePointer2 as Pointer, Headphones as Service, Star, UserRound as UserFilled } from '@/components/ui/icons.js';
import { PANEL_TYPE } from '../_utils/config.js';

const props = defineProps({
    praiseStat: { type: Number, default: 0 },
    collectStat: { type: Number, default: 0 },
    activePanel: { type: String, default: '' },
    showRightPanel: Boolean,
    isSelfAuthor: Boolean,
    authorActionLoading: Boolean,
    isFollowing: Boolean,
    followLabel: { type: String, default: '关注' },
    readingProgress: { type: Number, default: 0 }
});

defineEmits(['handleLike', 'handleFavorite', 'handleComment', 'handleFollow', 'handleAiChat', 'openDefaultPanel']);

const isPanelOpen = (panel) => props.showRightPanel && props.activePanel === panel;
const actions = computed(() => [
    { label: '目录', icon: List, event: 'openDefaultPanel', expanded: isPanelOpen(PANEL_TYPE.DEFAULT) },
    { label: '点赞', icon: Pointer, event: 'handleLike', pressed: Boolean(props.praiseStat) },
    { label: '收藏', icon: Star, event: 'handleFavorite', pressed: Boolean(props.collectStat) },
    { label: '评论', icon: ChatLineRound, event: 'handleComment', expanded: isPanelOpen(PANEL_TYPE.COMMENT) },
    { label: 'AI', icon: Service, event: 'handleAiChat', expanded: isPanelOpen(PANEL_TYPE.AI) },
    ...(!props.isSelfAuthor ? [{
        label: props.followLabel, icon: UserFilled, event: 'handleFollow',
        pressed: props.isFollowing, disabled: props.authorActionLoading
    }] : [])
]);
</script>
