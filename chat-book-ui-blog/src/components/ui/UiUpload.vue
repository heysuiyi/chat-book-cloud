<template>
    <div class="ui-file">
        <input ref="input" type="file" :accept="accept" hidden @change="upload" />
        <button type="button" class="ui-upload" @click="input?.click()"><slot /></button>
    </div>
</template>
<script setup>
import { ref } from 'vue';
const props = defineProps({ accept: String, beforeUpload: Function, httpRequest: { type: Function, required: true } });
const input = ref(null);

async function upload(event) {
    const [file] = event.target.files;
    event.target.value = '';
    if (file && await props.beforeUpload?.(file) !== false) {
        await props.httpRequest({ file });
    }
}
</script>
