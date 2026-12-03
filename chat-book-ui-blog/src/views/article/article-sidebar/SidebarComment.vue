<template>
    <div class="panel-content b-comment-panel c-sidebar-panel">
        <div class="panel-header c-sidebar-panel__header">
            <span class="title">评论 <span class="count" v-if="totalComments > 0">({{ totalComments }})</span></span>
        </div>

        <div class="input-section c-sidebar-panel__section">
            <UiInput v-model="mainCommentContent" type="textarea" :rows="3"
                placeholder="请输入您的评论... (Enter 发送，Shift+Enter 换行)" class="b-textarea" resize="none"
                @keydown="handleKeydown($event, true)" />
            <div class="input-actions">
                <UiButton type="primary" size="small" :loading="submitting" @click="handleMainSubmit"
                    :disabled="!mainCommentContent.trim()">发布评论</UiButton>
            </div>
        </div>

        <div class="comments-container c-sidebar-panel__body">
            <div class="comments-list" v-if="comments.length > 0">
                <div v-for="(comment, index) in comments" :key="comment.id || index" class="comment-item">
                    <div class="comment-main">
                        <div class="avatar-col">
                            <UiAvatar :size="32" :src="comment.headerImg" shape="square" />
                        </div>
                        <div class="content-col">
                            <div class="info-row">
                                <span class="username">{{ comment.username }}</span>
                                <span class="time">{{ formatRelativeTime(comment.createTime) }}</span>
                            </div>
                            <div class="text-row">
                                {{ comment.content }}
                            </div>
                            <div class="action-row">
                                <button type="button" class="ui-link" @click="toggleReply(comment.id)">
                                    {{ activeReplyId === comment.id ? '取消回复' : '回复' }}
                                </button>
                                <span v-if="comment.children && comment.children.length > 0"
                                    class="ui-divider ui-divider--vertical" aria-hidden="true"></span>
                                <button v-if="comment.children && comment.children.length > 0" type="button"
                                    class="ui-link" @click="toggleExpand(comment)">
                                    {{ comment.expanded ? '收起' : `查看回复 (${comment.children.length})` }}
                                </button>
                            </div>

                            <!-- Inline Reply Box -->
                            <div v-if="activeReplyId === comment.id" class="inline-reply-box">
                                <UiInput v-model="replyContent" size="small"
                                    :placeholder="`回复 ${comment.username}... (Enter 发送)`" ref="replyInputRef"
                                    @keydown="handleKeydown($event)">
                                    <template #append>
                                        <UiButton :loading="submitting" @click="submitReply">发送</UiButton>
                                    </template>
                                </UiInput>
                            </div>

                            <!-- Sub Comments -->
                            <div v-if="comment.expanded && comment.children && comment.children.length > 0"
                                class="sub-comments-wrapper">
                                <div v-for="(subComment, subIndex) in comment.children" :key="subComment.id || subIndex"
                                    class="sub-comment-item">
                                    <span class="sub-username">{{ subComment.username }}</span>
                                    <span v-if="subComment.replyToUser" class="reply-target"> 回复 {{
                                        subComment.replyToUser }}</span>
                                    <span class="sub-content">：{{ subComment.content }}</span>
                                    <div class="sub-meta">
                                        <span class="sub-time">{{ formatRelativeTime(subComment.createTime) }}</span>
                                        <button type="button" class="ui-link sub-action"
                                            @click="toggleReply(subComment.id)">
                                            {{ activeReplyId === subComment.id ? '取消' : '回复' }}
                                        </button>
                                    </div>

                                    <!-- Sub Comment Inline Reply -->
                                    <div v-if="activeReplyId === subComment.id" class="inline-reply-box sub-reply-box">
                                        <UiInput v-model="replyContent" size="small"
                                            :placeholder="`回复 ${subComment.username}... (Enter 发送)`"
                                            @keydown="handleKeydown($event)">
                                            <template #append>
                                                <UiButton :loading="submitting" @click="submitReply">发送</UiButton>
                                            </template>
                                        </UiInput>
                                    </div>
                                </div>
                            </div>
                        </div>
                    </div>
                </div>
            </div>

            <div v-else class="empty-state c-empty-panel c-empty-panel--plain">
                <span class="empty-text">暂无评论</span>
            </div>
        </div>
    </div>
</template>

<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { onMounted, toRef } from 'vue';
import { notify } from '@/utils/feedback.js';
import { useSidebarComment } from '../_hooks/useSidebarComment.js';

const props = defineProps({
    articleId: {
        type: [Number, String],
        required: true
    }
});

const selfPhoto = localStorage.getItem('avatar');

const articleIdRef = toRef(props, 'articleId');

const {
    mainCommentContent,
    replyContent,
    activeReplyId,
    comments,
    submitting,
    totalComments,
    queryCommentRequest,
    handleKeydown,
    handleMainSubmit,
    submitReply,
    toggleExpand,
    toggleReply
} = useSidebarComment(articleIdRef);

// Utility: Relative Time
const formatRelativeTime = (timeStr) => {
    if (!timeStr) return '';
    const date = new Date(timeStr);
    const now = new Date();
    const diff = now - date;

    const minute = 60 * 1000;
    const hour = 60 * minute;
    const day = 24 * hour;

    if (diff < minute) return '刚刚';
    if (diff < hour) return Math.floor(diff / minute) + '分钟前';
    if (diff < day) return Math.floor(diff / hour) + '小时前';
    if (diff < 7 * day) return Math.floor(diff / day) + '天前';

    return timeStr.split(' ')[0];
};

onMounted(() => {
    queryCommentRequest();
});
</script>
