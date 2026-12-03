<template>
    <div class="panel-content ai-panel c-sidebar-panel">
        <div class="panel-header c-sidebar-panel__header">
            <span class="ui-text--large"><b>AI 助手</b></span>
        </div>
        <div class="ai-chat-history c-sidebar-panel__body">
            <div v-for="(msg, idx) in aiChatHistory" :key="idx" class="ai-msg" :class="msg.role">
                <div class="msg-content">
                    <RichTextViewer
                        :html="renderMessageHtml(msg)"
                        variant="chat" />
                </div>
            </div>
        </div>
        <div class="ai-input-area c-sidebar-panel__footer">
            <UiInput v-model="aiMessage" placeholder="向AI讨论..." @keyup.enter="sendAiMessage">
                <template #append>
                    <UiButton @click="sendAiMessage">发送</UiButton>
                </template>
            </UiInput>
        </div>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import RichTextViewer from "@/components/common/rich-text/RichTextViewer.vue";
import { buildRichTextHtml } from "@/components/common/rich-text/content-pipeline.js";
import { useSidebarAI } from "../_hooks/useSidebarAI.js";

const { aiMessage, aiChatHistory, sendAiMessage } = useSidebarAI();

const renderMessageHtml = (message) => buildRichTextHtml(message?.content || '', message?.sourceFormat || 'markdown');
</script>
