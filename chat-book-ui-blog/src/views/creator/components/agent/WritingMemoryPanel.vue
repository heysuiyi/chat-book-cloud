<template>
    <details @toggle="toggle">
        <summary>我的写作偏好</summary>
        <p>此偏好可用于本账号的其他创作会话。点击「用于本次创作」后可在输入框中编辑。</p>
        <label>文章写法
            <select v-model="selected" :disabled="busy">
                <option value="">请选择</option>
                <option v-for="(label, key) in styles" :key="key" :value="key">{{ label }}</option>
            </select>
        </label>
        <button :disabled="busy || !selected" @click="run(save)">保存偏好</button>
        <button :disabled="busy || !saved" @click="run(apply)">用于本次创作</button>
        <button :disabled="busy || !saved" @click="run(remove)">删除偏好</button>
        <p role="status">{{ status }}</p>
    </details>
</template>
<script setup>
import { ref } from 'vue';
import request from '@/utils/http.js';
const props = defineProps({ sessionId: Number });
const emit = defineEmits(['apply']);
const endpoint = '/agent/writing-memory';
const styles = { CONCISE: '简洁叙述', EXAMPLES_FIRST: '先举例再解释', STEP_BY_STEP: '按步骤讲解' };
const saved = ref('');
const selected = ref('');
const status = ref('');
const busy = ref(false);
async function run(action) {
    if (busy.value) return;
    busy.value = true;
    try { await action(); }
    catch (error) { status.value = error.response?.data?.msg || error.message; }
    finally { busy.value = false; }
}
async function read() {
    const result = await request.get(endpoint, { params: { sessionId: props.sessionId } });
    saved.value = selected.value = result.style || '';
    status.value = saved.value ? '已保存：' + styles[saved.value] : '暂无写作偏好';
}
function toggle(event) {
    if (event.target.open) run(read);
}
async function save() {
    await request.put(endpoint, { sessionId: props.sessionId, style: selected.value });
    saved.value = selected.value;
    status.value = '已保存：' + styles[saved.value];
}
async function apply() {
    await read();
    if (saved.value) emit('apply', '本次文章写作偏好：' + styles[saved.value]);
}
async function remove() {
    await request.delete(endpoint, { params: { sessionId: props.sessionId } });
    saved.value = selected.value = '';
    status.value = '已删除写作偏好';
}
</script>
