<template>
    <section class="comment-panel c-sidebar-panel" :aria-labelledby="headingId">
        <header class="discussion-header" :class="{ 'is-compact': !showTitle }">
            <h2 :id="headingId" :class="{ 'discussion-sr-only': !showTitle }">评论</h2>
            <span v-if="!loading || comments.length" class="discussion-count">{{ totalComments }} 条</span>
        </header>
        <div class="discussion-body c-sidebar-panel__body">
            <div class="discussion-compose">
                <CommentComposer v-model="mainCommentContent" label="发表评论" :locked="submitting !== null"
                    :busy="submitting === 0" :error="errorFor(0)" @submit="submitComment(0)" />
                <p class="discussion-status" role="status">{{ message }}</p>
            </div>
            <UiRequestState v-if="loadError" state="error" message="评论加载失败" @retry="loadComments" />
            <UiRequestState v-else-if="loading && !comments.length" state="loading" message="正在加载评论…" />
            <UiRequestState v-else-if="!comments.length" message="还没有评论，欢迎分享你的看法。" />
            <ul v-if="comments.length" class="discussion-list" role="list" aria-label="评论列表">
                <li v-for="comment in comments" :key="comment.id" class="discussion-thread">
                    <CommentEntry :comment="comment">
                        <button type="button" class="ui-link" :disabled="submitting !== null"
                            :aria-expanded="activeReplyId === comment.id" @click="toggleReply(comment.id, $event)">
                            {{ activeReplyId === comment.id ? '取消回复' : '回复' }}
                        </button>
                        <button v-if="comment.children.length" type="button" class="ui-link"
                            :aria-controls="`${headingId}-replies-${comment.id}`" :aria-expanded="comment.expanded"
                            @click="comment.expanded = !comment.expanded">
                            {{ comment.expanded ? '收起回复' : `查看 ${comment.children.length} 条回复` }}
                        </button>
                    </CommentEntry>
                    <CommentComposer v-if="activeReplyId === comment.id" v-model="replyContent" reply
                        :label="`回复 ${comment.username || '读者'}`" :busy="submitting === comment.id"
                        :locked="submitting !== null" :error="errorFor(comment.id)"
                        @cancel="cancelReply" @submit="publishReply(comment.id)" />
                    <ul v-if="comment.children.length" v-show="comment.expanded" :id="`${headingId}-replies-${comment.id}`"
                        class="discussion-replies" role="list" aria-label="回复列表">
                        <li v-for="reply in comment.children" :key="reply.id">
                            <CommentEntry :comment="reply" compact>
                                <button type="button" class="ui-link" :disabled="submitting !== null"
                                    :aria-expanded="activeReplyId === reply.id" @click="toggleReply(reply.id, $event)">
                                    {{ activeReplyId === reply.id ? '取消回复' : '回复' }}
                                </button>
                            </CommentEntry>
                            <CommentComposer v-if="activeReplyId === reply.id" v-model="replyContent" reply
                                :label="`回复 ${reply.username || '读者'}`" :busy="submitting === reply.id"
                                :locked="submitting !== null" :error="errorFor(reply.id)"
                                @cancel="cancelReply" @submit="publishReply(reply.id)" />
                        </li>
                    </ul>
                </li>
            </ul>
        </div>
    </section>
</template>

<script setup>
import { nextTick, toRef, useId } from 'vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { useSidebarComment } from '../_hooks/useSidebarComment.js';
import CommentComposer from './CommentComposer.vue';
import CommentEntry from './CommentEntry.vue';

const props = defineProps({
    articleId: { type: [Number, String], required: true },
    showTitle: { type: Boolean, default: true }
});
const headingId = useId();
const {
    mainCommentContent, replyContent, activeReplyId, comments, totalComments, loading, loadError,
    submitting, submissionError, message, loadComments, setReply, submitComment
} = useSidebarComment(toRef(props, 'articleId'));
let replyTrigger;

function errorFor(id) {
    return submissionError.value?.parentId === id ? submissionError.value.text : undefined;
}

function toggleReply(id, event) {
    if (activeReplyId.value === id) {
        cancelReply();
        return;
    }
    replyTrigger = event.currentTarget;
    setReply(id);
}

function restoreReplyFocus() {
    const trigger = replyTrigger;
    replyTrigger = undefined;
    void nextTick(() => { if (trigger?.isConnected) trigger.focus({ preventScroll: true }); });
}

function cancelReply() {
    setReply(null);
    restoreReplyFocus();
}

async function publishReply(id) {
    if (await submitComment(id)) restoreReplyFocus();
}
</script>

<style scoped>
.comment-panel { color: var(--text-color-primary); }
.discussion-header { display: flex; align-items: center; justify-content: space-between; padding: var(--space-4); gap: var(--space-2); }
.discussion-header.is-compact { justify-content: flex-end; padding: 0 var(--space-4) var(--space-2); }
.discussion-sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
.discussion-header h2 { font-size: var(--font-size-large); }
.discussion-count { padding: 2px var(--space-2); border-radius: var(--border-radius-round); background: var(--bg-color-secondary); color: var(--text-color-secondary); font-size: var(--font-size-small); }
.discussion-body { display: grid; align-content: start; gap: var(--space-3); padding: 0 var(--space-4) var(--space-4); }
.discussion-compose { padding: var(--space-3); border-radius: var(--border-radius-large); background: color-mix(in srgb, var(--bg-color-base) 78%, var(--bg-color-white)); }
.discussion-status { color: var(--text-color-secondary); font-size: var(--font-size-small); }
.discussion-status:not(:empty) { margin-top: var(--space-2); }
.discussion-list, .discussion-replies { display: grid; gap: var(--space-3); list-style: none; }
.discussion-thread { display: grid; min-width: 0; gap: var(--space-3); padding: var(--space-3); border-radius: var(--border-radius-large); background: color-mix(in srgb, var(--bg-color-base) 54%, var(--bg-color-white)); }
.discussion-replies { padding-inline-start: var(--space-3); border-inline-start: 2px solid var(--border-color-base); }
.discussion-replies > li { display: grid; min-width: 0; gap: var(--space-2); }
</style>
