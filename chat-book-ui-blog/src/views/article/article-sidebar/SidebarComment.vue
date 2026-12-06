<template>
    <section class="comment-panel c-sidebar-panel" :aria-labelledby="headingId">
        <header class="discussion-header" :class="{ 'is-compact': !showTitle }">
            <h2 :id="headingId" :class="{ 'discussion-sr-only': !showTitle }">评论</h2>
            <span v-if="!loading || comments.length" class="discussion-count">{{ totalComments }} 条</span>
        </header>
        <div class="discussion-body c-sidebar-panel__body">
            <UiRequestState v-if="loadError" state="error" message="评论加载失败" @retry="loadComments" />
            <UiRequestState v-else-if="loading && !comments.length" state="loading" message="正在加载评论…" />
            <UiRequestState v-else-if="!comments.length" message="还没有评论，欢迎分享你的看法。" />
            <ul v-if="comments.length" class="discussion-list" role="list" aria-label="评论列表">
                <li v-for="comment in comments" :key="comment.id" class="discussion-thread">
                    <CommentEntry :comment="comment" :retrying="retrying" :retry-error="retryError"
                        @retry="retryAnswer" @citation="openCitation">
                        <button type="button" class="ui-link" :disabled="submitting !== null"
                            @click="startReply(comment, comment, $event)">回复
                        </button>
                    </CommentEntry>
                    <ul v-if="comment.children.length" v-show="comment.expanded" :id="`${headingId}-replies-${comment.id}`"
                        class="discussion-replies" role="list" aria-label="回复列表">
                        <li v-for="reply in comment.children" :key="reply.id">
                            <CommentEntry :comment="reply" compact :retrying="retrying" :retry-error="retryError"
                                @retry="retryAnswer" @citation="openCitation">
                                <button type="button" class="ui-link" :disabled="submitting !== null"
                                    @click="startReply(reply, comment, $event)">回复
                                </button>
                            </CommentEntry>
                        </li>
                    </ul>
                    <button v-if="comment.children.length" type="button" class="thread-toggle"
                        :aria-controls="`${headingId}-replies-${comment.id}`" :aria-expanded="comment.expanded"
                        @click="comment.expanded = !comment.expanded">
                        {{ comment.expanded ? '收起回复' : `展开 ${comment.children.length} 条回复` }}
                        <span class="thread-chevron" aria-hidden="true"></span>
                    </button>
                </li>
            </ul>
        </div>
        <footer class="discussion-dock">
            <p class="discussion-status" role="status">{{ citationMessage || message }}</p>
            <CommentComposer :key="activeReplyId ?? 0" ref="composer" v-model="draft" v-model:mention="mention" :label="activeReplyId !== null ? `回复 ${replyName}` : '发表评论'"
                :reply="activeReplyId !== null" :locked="submitting !== null" :busy="submitting !== null"
                :error="errorFor(activeReplyId ?? 0)" @submit="publish" @cancel="cancelReply" />
        </footer>
    </section>
</template>

<script setup>
import { computed, nextTick, ref, toRef, useId } from 'vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { useSidebarComment } from '../_hooks/useSidebarComment.js';
import CommentComposer from './CommentComposer.vue';
import CommentEntry from './CommentEntry.vue';

const props = defineProps({
    articleId: { type: [Number, String], required: true },
    showTitle: { type: Boolean, default: true },
    locateCitation: Function
});
const headingId = useId();
const {
    mainCommentContent, replyContent, activeReplyId, comments, totalComments, loading, loadError,
    submitting, submissionError, message, loadComments, setReply, submitComment,
    mainMention, replyMention, retrying, retryError, retryAnswer
} = useSidebarComment(toRef(props, 'articleId'));
let replyTrigger;
const composer = ref(null);
const replyThreadId = ref(null);
const replyName = ref('');
const citationMessage = ref('');

function openCitation(source) {
    citationMessage.value = props.locateCitation?.(source) ? '' : '当前版本中找不到该段，仍可在评论中查看原文摘录。';
}
const draft = computed({
    get: () => activeReplyId.value === null ? mainCommentContent.value : replyContent.value,
    set: value => { (activeReplyId.value === null ? mainCommentContent : replyContent).value = value; }
});

const mention = computed({
    get: () => activeReplyId.value === null ? mainMention.value : replyMention.value,
    set: value => { (activeReplyId.value === null ? mainMention : replyMention).value = value; }
});

function errorFor(id) {
    return submissionError.value?.parentId === id ? submissionError.value.text : undefined;
}

function startReply(target, thread, event) {
    replyTrigger = event.currentTarget;
    if (activeReplyId.value !== target.id) setReply(target.id);
    replyThreadId.value = thread.id;
    replyName.value = target.username || '读者';
    void nextTick(() => composer.value?.focus());
}

function restoreReplyFocus() {
    const trigger = replyTrigger;
    replyTrigger = undefined;
    replyName.value = '';
    replyThreadId.value = null;
    void nextTick(() => {
        if (trigger?.isConnected) trigger.focus({ preventScroll: true });
        if (document.activeElement !== trigger) composer.value?.focus();
    });
}

function cancelReply() {
    setReply(null);
    restoreReplyFocus();
}

async function publish() {
    citationMessage.value = '';
    const id = activeReplyId.value ?? 0;
    const threadId = replyThreadId.value;
    if (!await submitComment(id)) return;
    if (!id) return;
    const thread = comments.value.find(item => item.id === threadId);
    if (thread) thread.expanded = true;
    restoreReplyFocus();
}
</script>

<style scoped>
.comment-panel { color: var(--text-color-primary); }
.discussion-header { display: flex; flex: none; align-items: center; justify-content: space-between; padding: var(--space-4); gap: var(--space-2); }
.discussion-header.is-compact { justify-content: flex-end; padding: 0 var(--space-4) var(--space-2); }
.discussion-sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
.discussion-header h2 { font-size: var(--font-size-large); }
.discussion-count { padding: 2px var(--space-2); border-radius: var(--border-radius-round); background: var(--bg-color-secondary); color: var(--text-color-secondary); font-size: var(--font-size-small); }
.discussion-body { display: grid; align-content: start; gap: var(--space-3); padding: 0 var(--space-4) var(--space-3); overscroll-behavior: contain; }
.discussion-dock { flex: none; padding: var(--space-3) var(--space-4); background: color-mix(in srgb, var(--bg-color-base) 75%, var(--bg-color-white)); }
.discussion-status { color: var(--text-color-secondary); font-size: var(--font-size-small); }
.discussion-status:not(:empty) { margin-bottom: var(--space-2); }
.discussion-list, .discussion-replies { display: grid; gap: var(--space-3); list-style: none; }
.discussion-thread { display: grid; min-width: 0; gap: var(--space-2); padding-block: var(--space-2); }
.discussion-thread + .discussion-thread { border-block-start: 1px solid var(--border-color-light); }
.discussion-replies { margin-inline-start: 40px; }
.discussion-replies > li { display: grid; min-width: 0; gap: var(--space-2); }
.thread-toggle { display: inline-flex; justify-self: start; align-items: center; gap: var(--space-1); margin-inline-start: 40px; border: 0; background: none; color: var(--text-color-secondary); font: inherit; font-size: var(--font-size-small); min-height: var(--control-height-small); }
.thread-toggle:hover { color: var(--color-primary-active); }
.thread-chevron { width: 6px; height: 6px; margin-inline-start: 3px; border: solid currentColor; border-width: 0 1.5px 1.5px 0; transform: translateY(-2px) rotate(45deg); }
.thread-toggle[aria-expanded="true"] .thread-chevron { transform: translateY(1px) rotate(225deg); }
.thread-toggle:focus-visible, .discussion-body :deep(button:focus-visible) { outline: var(--focus-ring-width) solid var(--color-primary); outline-offset: 2px; }
@media (max-width: 820px) {
    .discussion-dock { padding-bottom: max(var(--space-3), env(safe-area-inset-bottom)); }
}
</style>
