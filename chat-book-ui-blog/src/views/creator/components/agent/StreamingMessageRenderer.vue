<template>
    <div class="streaming-message-renderer">
        <RichTextViewer
            class="streaming-message-renderer__viewer"
            :html="renderedHtml"
            :animate-stream="streaming"
            variant="chat" />
    </div>
</template>

<script setup>
import { computed } from 'vue';

import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import {
    buildRichTextHtml,
    buildStreamingRichTextHtml
} from '@/components/common/rich-text/content-pipeline.js';


const props = defineProps({
    content: {
        type: String,
        default: ''
    },
    streaming: {
        type: Boolean,
        default: false
    }
});

const renderedHtml = computed(() => props.streaming
    ? buildStreamingRichTextHtml(props.content, 'markdown')
    : buildRichTextHtml(props.content, 'markdown'));
</script>

<style scoped>
.streaming-message-renderer {
    width: 100%;
    color: inherit;
}

.streaming-message-renderer__viewer {
    width: 100%;
}

.streaming-message-renderer :deep(.rich-text-viewer__body > :first-child) {
    margin-top: 0;
}

.streaming-message-renderer :deep(.rich-text-viewer__body > :last-child) {
    margin-bottom: 0;
}
</style>
