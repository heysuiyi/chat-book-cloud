<template>
    <div class="chat-workspace">
        <Teleport to="#workspace-chat-conversations" defer>
            <p v-if="friendsLoading" class="chat-status" role="status">正在加载会话…</p>
            <div v-else-if="friendsFailed" class="chat-status" role="alert">
                <p>会话加载失败</p>
                <button class="chat-button" type="button" @click="loadFriends">重试</button>
            </div>
            <ul v-else-if="friends.length" class="chat-friends" aria-label="会话列表">
                <li v-for="friend in friends" :key="friend.userId">
                    <ChatUserCard :friend="friend" :active="selectedFriend?.userId === friend.userId"
                        @click="openConversation(friend)" />
                </li>
            </ul>
            <p v-else class="chat-status">暂无会话</p>
        </Teleport>

        <section class="chat-thread" aria-label="当前对话">
            <template v-if="selectedFriend">
                <header class="thread-heading">
                    <button class="chat-button chat-back" type="button" aria-label="返回会话列表" @click="returnToConversations">
                        <el-icon><ArrowLeft /></el-icon>
                    </button>
                    <el-avatar :size="38" :src="selectedFriend.photo">{{ selectedFriend.username?.slice(0, 1) }}</el-avatar>
                    <h2>{{ selectedFriend.username }}</h2>
                    <span v-if="!connected" class="connection-status">连接未就绪</span>
                </header>

                <div ref="messageList" class="chat-messages" role="log" aria-label="聊天消息">
                    <p v-if="historyLoading" class="chat-status" role="status">正在加载消息…</p>
                    <div v-else-if="historyFailed" class="chat-status" role="alert">
                        <p>聊天记录加载失败</p>
                        <button class="chat-button" type="button" @click="selectFriend(selectedFriend)">重试</button>
                    </div>
                    <p v-else-if="!messages.length" class="chat-status">暂无消息</p>
                    <div v-if="messages.length" class="chat-message-stream">
                        <ChatMessage v-for="(message, index) in messages" :key="message.id ?? index" :message="message" />
                    </div>
                </div>

                <form class="chat-composer" @submit.prevent="sendMessage">
                    <textarea v-model="newMessage" maxlength="500" rows="2" aria-label="消息内容"
                        placeholder="输入消息" @keydown.enter="handleEnter"></textarea>
                    <div class="chat-composer-actions">
                        <span>{{ newMessage.length }}/500</span>
                        <button class="chat-button chat-send" type="submit" :disabled="!connected || !newMessage.trim()">
                            <el-icon aria-hidden="true"><Promotion /></el-icon> 发送
                        </button>
                    </div>
                </form>
            </template>

            <div v-else class="chat-thread-empty">
                <span class="chat-empty-icon" aria-hidden="true"><el-icon><ChatDotRound /></el-icon></span>
                <p>选择一个会话开始聊天</p>
            </div>
        </section>
    </div>
</template>

<script setup>
import { inject, onMounted, onUnmounted } from 'vue';
import { ArrowLeft, ChatDotRound, Promotion } from '@element-plus/icons-vue';
import ChatUserCard from './components/ChatUserCard.vue';
import ChatMessage from './components/ChatMsgCard.vue';
import { useChatLogic } from './Chat/_hooks/useChatLogic.js';

const {
    friends, friendsLoading, friendsFailed, messages, historyLoading, historyFailed, selectedFriend,
    messageList, newMessage, connected, loadFriends, selectFriend, closeConversation, sendMessage, initChat, destroyChat
} = useChatLogic();
const mobilePanel = inject('workspaceMobilePanel');

function openConversation(friend) {
    mobilePanel?.close();
    selectFriend(friend);
}

function returnToConversations() {
    closeConversation();
    mobilePanel?.open();
}

function handleEnter(event) {
    if (event.shiftKey || event.isComposing) return;
    event.preventDefault();
    sendMessage();
}

onMounted(initChat);
onUnmounted(destroyChat);
</script>

<style scoped>
.chat-workspace {
    --chat-card: var(--bg-color-white);
    --chat-tint: color-mix(in srgb, var(--color-primary) 10%, var(--chat-card));
    display: flex;
    height: calc(100dvh - 24px);
    min-height: 0;
    padding: 12px;
    color: var(--text-color-primary);
}

.chat-friends { margin: 0; padding: 0; list-style: none; }
.chat-friends li + li { margin-top: 4px; }
.chat-thread {
    flex: 1;
    display: flex;
    flex-direction: column;
    min-width: 0;
    min-height: 0;
    border-radius: 14px;
    background: var(--chat-card);
}

.thread-heading {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 12px 16px;
    border-radius: 14px 14px 0 0;
    background: color-mix(in srgb, var(--chat-card) 55%, var(--workspace-content-surface));
}
.thread-heading h2 { min-width: 0; margin: 0; overflow-wrap: anywhere; font-size: 16px; font-weight: 650; }
.thread-heading .el-avatar { flex-shrink: 0; }
.connection-status { margin-left: auto; color: var(--text-color-secondary); font-size: 12px; text-align: right; }
.chat-back { display: none; }
.chat-messages {
    flex: 1;
    min-height: 0;
    min-width: 0;
    overflow-y: auto;
    overscroll-behavior: contain;
    padding: 16px clamp(12px, 3vw, 32px);
}
.chat-message-stream { display: flex; flex-direction: column; justify-content: flex-end; min-height: 100%; }
.chat-status { --chat-tint: var(--workspace-selection); padding: 16px 8px; text-align: center; color: var(--text-color-secondary); font-size: 13px; }
.chat-status .chat-button { margin-top: 8px; }
.chat-thread-empty { margin: auto; padding: 16px; text-align: center; color: var(--text-color-secondary); font-size: 14px; }
.chat-empty-icon {
    display: grid;
    place-items: center;
    width: 50px;
    height: 50px;
    margin: 0 auto 12px;
    border-radius: 14px;
    background: var(--chat-tint);
    color: var(--color-primary-active);
    font-size: 24px;
}

.chat-composer {
    flex-shrink: 0;
    margin: 0 clamp(12px, 3vw, 28px) 16px;
    padding: 10px;
    border-radius: 12px;
    background: var(--workspace-content-surface);
}
.chat-composer:focus-within { box-shadow: inset 0 0 0 1px var(--color-primary); }
.chat-composer textarea {
    display: block;
    width: 100%;
    max-height: 112px;
    padding: 6px;
    resize: vertical;
    border: 0;
    outline: 0;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    font-size: 14px;
}
.chat-composer-actions { display: flex; align-items: center; justify-content: flex-end; gap: 12px; font-size: 12px; color: var(--text-color-secondary); }
.chat-button {
    padding: 7px 11px;
    border: 0;
    border-radius: 8px;
    background: var(--chat-tint);
    color: var(--color-primary-active);
    font: inherit;
    font-size: 13px;
}
.chat-button:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }
.chat-send { display: inline-flex; align-items: center; gap: 5px; background: var(--color-primary-active); color: var(--chat-card); }
.chat-send:disabled { background: var(--chat-tint); color: var(--text-color-secondary); cursor: default; }

@media (max-width: 820px) {
    .chat-workspace { height: 100dvh; padding: 0; }
    .chat-thread { border-radius: 0; }
    .chat-back { display: inline-grid; place-items: center; width: 36px; height: 36px; padding: 0; flex-shrink: 0; }
    .thread-heading { padding-inline: 10px; border-radius: 0; }
    .chat-composer { margin: 0 8px max(8px, env(safe-area-inset-bottom)); }
}
</style>
