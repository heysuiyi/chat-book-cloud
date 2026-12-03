<template>
    <div class="chat-workspace">
        <Teleport to="#workspace-chat-conversations" defer>
            <div class="conversation-toolbar">
                <label v-if="friends.length" class="conversation-search__field">
                    <UiIcon aria-hidden="true"><Search /></UiIcon>
                    <input v-model="query" type="search" aria-label="搜索好友" placeholder="搜索好友"
                        @keydown.esc="clearSearch" />
                </label>
                <RouterLink class="chat-button chat-button--quiet find-people-link"
                    :class="{ 'is-current': !conversationVisible }"
                    :to="discoveryLocation" @click="mobilePanel?.close()">
                    <UiIcon aria-hidden="true"><Plus /></UiIcon>
                    查找用户
                </RouterLink>
            </div>
            <p v-if="friendsLoading && !friends.length" class="sidebar-status" role="status">正在加载会话…</p>
            <div v-else-if="friendsFailed" class="sidebar-status" role="alert">
                <span>会话加载失败</span>
                <button class="chat-button chat-button--quiet" type="button" @click="loadFriends">重试</button>
            </div>
            <ul v-if="visibleFriends.length" class="chat-friends" aria-label="会话列表">
                <li v-for="friend in visibleFriends" :key="friend.userId">
                    <ChatUserCard :friend="friend" :active="conversationVisible && selectedFriend?.userId === friend.userId"
                        @click="openConversation(friend)" />
                </li>
            </ul>
            <p v-else-if="!friendsLoading && !friendsFailed" class="sidebar-status" role="status">
                {{ friends.length ? '没有匹配的好友' : '互相关注后，好友会出现在这里' }}
            </p>
        </Teleport>

        <RouterView v-slot="{ Component }">
            <section v-if="Component" ref="discoveryPane" class="chat-discovery-pane" aria-label="查找用户" tabindex="-1">
                <component :is="Component" @relationship-changed="loadFriends" />
            </section>
        </RouterView>

        <section v-show="conversationVisible" class="chat-thread" aria-label="当前对话">
            <header class="thread-heading">
                <button v-if="selectedFriend" class="chat-button chat-back" type="button" aria-label="返回会话列表"
                    @click="returnToConversations">
                    <UiIcon aria-hidden="true"><ArrowLeft /></UiIcon>
                </button>
                <UiAvatar v-if="selectedFriend" class="thread-avatar" :size="34" :src="selectedFriend.photo">
                    {{ selectedFriend.username?.slice(0, 1) }}
                </UiAvatar>
                <h1 ref="threadTitle" tabindex="-1" :title="selectedFriend?.username">{{ selectedFriend?.username || '好友聊天' }}</h1>
                <span class="connection-status" :class="{ 'is-connected': connected }" role="status">
                    {{ connected ? '已连接' : '连接未就绪' }}
                </span>
            </header>

            <div v-if="selectedFriend" class="thread-body">
                <div ref="messageList" class="chat-messages" role="log" aria-label="聊天消息"
                    :aria-busy="historyLoading" @scroll.passive="handleMessageScroll">
                    <p v-if="historyLoading" class="chat-status" role="status">正在加载消息…</p>
                    <div v-else-if="historyFailed" class="chat-status" role="alert">
                        <p>聊天记录加载失败</p>
                        <button class="chat-button chat-button--quiet" type="button"
                            @click="selectFriend(selectedFriend)">重试</button>
                    </div>
                    <div v-else-if="!messages.length" class="thread-empty thread-empty--conversation">
                        <span class="thread-empty__icon" aria-hidden="true"><UiIcon><ChatRound /></UiIcon></span>
                        <h2>还没有聊天记录</h2>
                        <p>给 {{ selectedFriend.username }} 发一条消息吧。</p>
                    </div>
                    <div v-if="messages.length" class="chat-message-stream">
                        <button v-if="hasOlder" class="chat-button chat-button--quiet older-messages" type="button"
                            :disabled="olderLoading" @click="loadOlderMessages">
                            <UiIcon aria-hidden="true"><ArrowUp /></UiIcon>
                            {{ olderLoading ? '正在加载…' : '加载更早的消息' }}
                        </button>
                        <template v-for="{ message, day, clock, grouped } in timeline" :key="message.id">
                            <div v-if="day" class="thread-day" role="separator" :aria-label="day">
                                <span aria-hidden="true">{{ day }}</span>
                            </div>
                            <ChatMessage :message="message" :grouped="grouped" :clock="clock" />
                        </template>
                    </div>
                </div>
                <button v-if="awayFromLatest" class="chat-button jump-to-latest" type="button" @click="jumpToLatest">
                    <UiIcon aria-hidden="true"><ArrowDown /></UiIcon> 回到最新
                </button>
            </div>

            <div v-else class="thread-empty">
                <span class="thread-empty__icon" aria-hidden="true"><UiIcon><ChatDotRound /></UiIcon></span>
                <h2>选择好友开始聊天</h2>
                <p>从会话列表打开你想继续的对话。</p>
                <button class="chat-button chat-button--quiet thread-empty__open" type="button" @click="returnToConversations">
                    打开会话列表
                </button>
            </div>

            <div v-if="selectedFriend" class="composer-area">
                <form class="chat-composer" @submit.prevent="sendMessage">
                    <textarea v-model="newMessage" maxlength="500" rows="2" aria-label="消息内容"
                        :placeholder="`发消息给 ${selectedFriend.username}`" @keydown.enter="handleEnter"></textarea>
                    <div class="composer-footer">
                        <span class="composer-shortcut">Enter 发送 · Shift + Enter 换行</span>
                        <span class="composer-count">{{ newMessage.length }}/500</span>
                        <button class="chat-button chat-send" type="submit"
                            :disabled="!connected || sending || !newMessage.trim()">
                            <span>{{ sending ? '发送中…' : '发送' }}</span>
                            <UiIcon aria-hidden="true"><Promotion /></UiIcon>
                        </button>
                    </div>
                </form>
            </div>
        </section>
    </div>
</template>

<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { computed, inject, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ArrowDown, ArrowLeft, ArrowUp, MessageCircleMore as ChatDotRound, MessageCircle as ChatRound, Plus, Send as Promotion, Search } from '@/components/ui/icons.js';
import ChatUserCard from './components/ChatUserCard.vue';
import ChatMessage from './components/ChatMsgCard.vue';
import { useChatLogic } from './Chat/_hooks/useChatLogic.js';
import { formatMessageClock, formatMessageDay, isSameMessageDay, parseMessageTime } from './Chat/_utils/messageTime.js';

const route = useRoute();
const router = useRouter();
const conversationVisible = computed(() => route.name !== 'UserSearch' && route.name !== 'ChatPublicProfile');
const discoveryLocation = computed(() => ({
    name: 'UserSearch',
    query: conversationVisible.value ? undefined : route.query
}));
const {
    friends, friendsLoading, friendsFailed, messages, historyLoading, historyFailed, selectedFriend,
    messageList, newMessage, connected, sending, hasOlder, olderLoading, loadFriends, selectFriend,
    closeConversation, loadOlderMessages, awayFromLatest, handleMessageScroll, jumpToLatest, sendMessage, initChat, destroyChat
} = useChatLogic(conversationVisible);
const mobilePanel = inject('workspaceMobilePanel');
const query = ref('');
const threadTitle = ref(null);
const discoveryPane = ref(null);
const visibleFriends = computed(() => {
    const keyword = query.value.trim().toLocaleLowerCase();
    return keyword ? friends.value.filter(friend => friend.username?.toLocaleLowerCase().includes(keyword)) : friends.value;
});
const timeline = computed(() => {
    let previousTime = null;
    let previousSender;
    return messages.value.map(message => {
        const currentTime = parseMessageTime(message.sentTime);
        const sameDay = isSameMessageDay(currentTime, previousTime);
        const gap = sameDay ? Math.abs(currentTime - previousTime) : Infinity;
        const grouped = message.sender === previousSender && gap < 5 * 60 * 1000;
        const day = currentTime && !sameDay ? formatMessageDay(currentTime) : '';
        const clock = currentTime && !grouped ? formatMessageClock(currentTime) : '';
        previousTime = currentTime;
        previousSender = message.sender;
        return { message, grouped, day, clock };
    });
});

async function openConversation(friend) {
    mobilePanel?.close();
    if (!conversationVisible.value) await router.push({ name: 'Chat' });
    selectFriend(friend);
    await nextTick();
    threadTitle.value?.focus({ preventScroll: true });
}

watch(() => route.name, () => {
    if (!conversationVisible.value) {
        discoveryPane.value?.focus({ preventScroll: true });
    } else {
        threadTitle.value?.focus({ preventScroll: true });
        if (selectedFriend.value && !awayFromLatest.value) jumpToLatest();
    }
}, { flush: 'post' });

watch(() => route.fullPath, () => {
    if (discoveryPane.value) discoveryPane.value.scrollTop = 0;
}, { flush: 'post' });

function returnToConversations() {
    closeConversation();
    mobilePanel?.open();
}

function clearSearch(event) {
    if (!query.value) return;
    event.preventDefault();
    event.stopPropagation();
    query.value = '';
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
    --chat-paper: var(--bg-color-white);
    --chat-canvas: color-mix(in srgb, var(--workspace-content-surface) 80%, var(--chat-paper));
    --chat-border: color-mix(in srgb, var(--text-color-primary) 11%, transparent);
    --chat-accent: var(--color-primary-active);
    --chat-tint: color-mix(in srgb, var(--color-primary) 13%, var(--chat-paper));
    --chat-inset: clamp(18px, 4vw, 48px);
    height: var(--workspace-viewport-height, 100dvh);
    max-height: var(--workspace-viewport-height, 100dvh);
    min-height: 0;
    min-width: 0;
    display: flex;
    background: var(--chat-paper);
    color: var(--text-color-primary);
}
.chat-workspace.route-view { flex: none; }

.conversation-toolbar { display: flex; align-items: stretch; gap: 8px; margin: 0 2px 14px; }
.find-people-link { flex-shrink: 0; margin-inline-start: auto; text-decoration: none; white-space: nowrap; }
.find-people-link.is-current { background: var(--workspace-selection); }
.conversation-search__field {
    display: flex;
    flex: 1;
    min-width: 0;
    align-items: center;
    gap: 8px;
    min-height: 39px;
    padding-inline: 10px;
    border: 1px solid color-mix(in srgb, var(--text-color-primary) 12%, transparent);
    border-radius: 9px;
    background: var(--bg-color-white);
    color: var(--text-color-secondary);
}
.conversation-search__field:focus-within { border-color: var(--color-primary); }
.conversation-search input {
    width: 100%;
    min-width: 0;
    padding: 0;
    border: 0;
    outline: none;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    font-size: 13px;
}
.conversation-search input::placeholder { color: var(--text-color-secondary); }
.chat-friends { display: grid; gap: 4px; margin: 0; padding: 0; list-style: none; }
.sidebar-status { display: grid; gap: 8px; justify-items: center; padding: 16px 4px; color: var(--text-color-secondary); }

.chat-thread { display: flex; flex: 1; flex-direction: column; min-width: 0; min-height: 0; }
.chat-discovery-pane {
    flex: 1;
    min-width: 0;
    min-height: 0;
    overflow-y: auto;
    overscroll-behavior: contain;
    background: var(--chat-canvas);
}
.chat-discovery-pane:focus { outline: none; }
.thread-heading {
    display: flex;
    align-items: center;
    flex-shrink: 0;
    gap: 12px;
    min-height: var(--workspace-toolbar-min-height);
    padding-block: var(--workspace-toolbar-padding-block);
    padding-inline: var(--chat-inset);
    border-bottom: 1px solid var(--chat-border);
}
.thread-heading h1 { min-width: 0; margin: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 18px; line-height: 1.3; font-weight: 700; }
.thread-heading h1:focus { outline: none; }
.thread-avatar { flex-shrink: 0; background: var(--chat-tint); color: var(--chat-accent); font-size: 16px; font-weight: 700; }
.connection-status {
    display: inline-flex;
    align-items: center;
    flex-shrink: 0;
    gap: 6px;
    margin-left: auto;
    padding: 4px 9px;
    border: 1px solid var(--chat-border);
    border-radius: 20px;
    color: var(--text-color-secondary);
    font-size: 11px;
    white-space: nowrap;
}
.connection-status::before { content: ''; width: 6px; height: 6px; border-radius: 50%; background: #c18a31; }
.connection-status.is-connected::before { background: #279168; }
.chat-back { display: none; }

.thread-body { position: relative; display: flex; flex: 1; flex-direction: column; min-height: 0; background: var(--chat-canvas); }
.chat-messages {
    flex: 1;
    min-height: 0;
    min-width: 0;
    overflow-y: auto;
    overflow-anchor: none;
    overscroll-behavior: contain;
    padding: 22px var(--chat-inset);
}
.chat-message-stream { display: flex; flex-direction: column; justify-content: flex-end; width: min(100%, 1000px); min-height: 100%; margin-inline: auto; }
.thread-day {
    display: flex;
    align-items: center;
    gap: 12px;
    width: min(100%, 240px);
    margin: 22px auto 18px;
    color: var(--text-color-secondary);
    font-size: 12px;
    white-space: nowrap;
}
.thread-day::before, .thread-day::after { content: ''; flex: 1; height: 1px; background: var(--chat-border); }
.older-messages { align-self: center; }
.jump-to-latest {
    position: absolute;
    inset: auto max(var(--chat-inset), calc((100% - 1000px) / 2)) 12px auto;
    border: 1px solid var(--chat-border);
    background: var(--chat-paper);
    color: var(--chat-accent);
    box-shadow: 0 4px 18px color-mix(in srgb, var(--text-color-primary) 10%, transparent);
}
.chat-status { display: grid; justify-items: center; gap: 10px; padding: 24px 8px; color: var(--text-color-secondary); }
.chat-status p { margin: 0; }
.thread-empty {
    display: grid;
    align-content: center;
    justify-items: center;
    align-self: stretch;
    flex: 1;
    min-height: 0;
    padding: 24px;
    background: radial-gradient(ellipse at 50% 44%, var(--chat-tint), transparent 54%), var(--chat-canvas);
    text-align: center;
}
.thread-empty--conversation { height: 100%; background: none; }
.thread-empty__icon {
    display: grid;
    place-items: center;
    width: 68px;
    height: 68px;
    margin-bottom: 18px;
    border: 1px solid var(--chat-border);
    border-radius: 21px;
    background: var(--chat-paper);
    color: var(--chat-accent);
    font-size: 30px;
    box-shadow: 0 10px 28px color-mix(in srgb, var(--chat-accent) 10%, transparent);
}
.thread-empty h2 { margin: 0; font-size: clamp(17px, 2.5vw, 22px); line-height: 1.35; font-weight: 700; }
.thread-empty p { margin: 7px 0 0; color: var(--text-color-secondary); font-size: 13px; line-height: 1.6; }

.composer-area {
    flex-shrink: 0;
    padding: 12px var(--chat-inset) max(14px, env(safe-area-inset-bottom));
    border-top: 1px solid var(--chat-border);
    background: var(--chat-paper);
}
.chat-composer {
    width: min(100%, 1000px);
    margin-inline: auto;
    padding: 9px 10px 8px;
    border: 1px solid var(--chat-border);
    border-radius: 14px;
    background: var(--chat-canvas);
}
.chat-composer:focus-within { border-color: var(--color-primary); }
.chat-composer textarea {
    display: block;
    width: 100%;
    max-height: 112px;
    padding: 4px;
    resize: vertical;
    border: 0;
    outline: 0;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    font-size: 15px;
    line-height: 1.5;
}
.chat-composer textarea::placeholder { color: var(--text-color-secondary); }
.composer-footer { display: flex; align-items: center; justify-content: flex-end; gap: 10px; color: var(--text-color-secondary); font-size: 12px; }
.composer-shortcut { margin-right: auto; padding-inline-start: 4px; }
.composer-count { font-variant-numeric: tabular-nums; white-space: nowrap; }
.chat-button {
    align-items: center;
    justify-content: center;
    gap: 5px;
    min-height: 34px;
    padding: 5px 11px;
    border-radius: 9px;
    font: inherit;
    font-size: 13px;
    line-height: 1.25;
    font-weight: 600;
    cursor: pointer;
}
.chat-button--quiet {
    display: inline-flex;
    border: 1px solid color-mix(in srgb, var(--text-color-primary) 12%, transparent);
    background: var(--bg-color-white);
    color: var(--color-primary-active);
}
.chat-button--quiet:hover, .jump-to-latest:hover { background: var(--workspace-selection); }
.chat-button:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }
.chat-button:disabled { cursor: default; }
.chat-send {
    display: inline-flex;
    min-width: 75px;
    border: 1px solid transparent;
    background: var(--chat-accent);
    color: #fff;
    white-space: nowrap;
}
.chat-send:not(:disabled):hover { background: color-mix(in srgb, var(--chat-accent) 85%, #000); }
.chat-send:disabled { background: var(--chat-tint); color: var(--text-color-secondary); }

.thread-empty__open { display: none; }
@media (max-width: 820px) {
    .chat-workspace { --chat-inset: clamp(10px, 3vw, 22px); }
    .chat-back {
        display: inline-flex;
        flex: 0 0 40px;
        min-height: 34px;
        padding: 0;
        border: 0;
        background: var(--chat-tint);
        color: var(--chat-accent);
        font-size: 16px;
    }
    .thread-heading { gap: 8px; }
    .thread-heading h1 { font-size: 16px; }
    .chat-messages { padding-block: 12px; }
    .composer-area { padding-block-start: 8px; }
    .chat-composer textarea { font-size: 16px; }
    .composer-shortcut { display: none; }
    .chat-send { min-height: 40px; }
    .thread-empty__open { display: inline-flex; margin-top: 16px; }
}

@media (max-width: 380px) {
    .thread-heading .thread-avatar { display: none; }
}
</style>
