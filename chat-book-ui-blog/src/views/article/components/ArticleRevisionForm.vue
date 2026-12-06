<template>
    <section class="revision-form" aria-label="修订后送审">
        <UiRequestState v-if="loading" state="loading" message="正在读取稿件…" />
        <UiRequestState v-else-if="loadError" state="error" :message="loadError" @retry="load" />
        <form v-else @submit.prevent="submit">
            <p>提交后会锁定这一版供审核。审核期间文章继续下架。</p>
            <label>标题 <UiInput v-model="draft.title" maxlength="48" required /></label>
            <label>摘要 <UiInput v-model="draft.summary" type="textarea" :rows="2" maxlength="255" /></label>
            <label>
                正文格式
                <select v-model="draft.contentFormat">
                    <option value="MARKDOWN">Markdown</option>
                    <option value="HTML">HTML</option>
                </select>
            </label>
            <label>正文 <UiInput v-model="draft.content" type="textarea" :rows="12" maxlength="1000000" required /></label>
            <label>修改说明 <UiInput v-model="reason" type="textarea" :rows="3" maxlength="500" required /></label>
            <p v-if="submitError" role="alert">{{ submitError }}</p>
            <UiButton native-type="submit" type="primary" :disabled="!canSubmit" :loading="submitting">提交修订稿</UiButton>
        </form>
        <UiButton :disabled="submitting" @click="$emit('close')">取消修订</UiButton>
    </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { getModerationRevisionBase, submitModerationRevision } from '@/views/article/_domain/article.js';

const props = defineProps({ articleId: { type: Number, required: true }, moderationId: { type: Number, required: true } });
const emit = defineEmits(['close', 'submitted']);
const draft = ref(null);
const reason = ref('');
const loading = ref(true);
const loadError = ref('');
const submitError = ref('');
const submitting = ref(false);
const canSubmit = computed(() => !!(draft.value?.title?.trim() && draft.value?.content?.trim() && reason.value.trim()));

async function load() {
    loading.value = true;
    loadError.value = '';
    try {
        const base = await getModerationRevisionBase(props.articleId, props.moderationId);
        draft.value = { title: base.title ?? '', summary: base.summary ?? '', content: base.content ?? '',
            contentFormat: base.contentFormat };
    } catch (error) {
        loadError.value = error?.message || '稿件读取失败，请重试';
    } finally {
        loading.value = false;
    }
}

async function submit() {
    if (!canSubmit.value || submitting.value) return;
    submitting.value = true;
    submitError.value = '';
    try {
        await submitModerationRevision(props.articleId, props.moderationId, { ...draft.value, reason: reason.value.trim() });
        emit('submitted');
    } catch (error) {
        submitError.value = error?.message || '修订稿提交失败，请重试';
    } finally {
        submitting.value = false;
    }
}

onMounted(load);
</script>

<style scoped>
.revision-form { display: grid; justify-items: start; gap: 10px; width: min(100%, 42rem); margin-top: 12px; }
.revision-form form { display: grid; gap: 10px; width: 100%; justify-items: start; }
.revision-form label { display: grid; width: 100%; gap: 4px; }
.revision-form select { justify-self: start; }
</style>
