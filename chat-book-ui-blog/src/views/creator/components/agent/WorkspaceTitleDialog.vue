<template>
    <UiOverlay :model-value="true" :title="renaming ? '重命名文章' : '新建文章'" width="400px"
        :dismissible="!saving" class="workspace-title-dialog" @update:model-value="emit('close')">
        <form @submit.prevent="save">
            <UiInput v-model="title" aria-label="文章标题" placeholder="输入文章标题" maxlength="48"
                autofocus autocomplete="off" :readonly="saving" :aria-invalid="!!error"
                @focus.once="$event.target.select()" @input="error = ''" />
            <p v-if="error" role="alert">{{ error }}</p>
            <div class="ui-confirm-actions">
                <UiButton :disabled="saving" @click="emit('close')">取消</UiButton>
                <UiButton type="primary" native-type="submit" :loading="saving" :disabled="!valid">
                    {{ renaming ? '保存' : '创建' }}
                </UiButton>
            </div>
        </form>
    </UiOverlay>
</template>

<script setup>
import { computed, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';

const props = defineProps({
    initialTitle: { type: String, required: true },
    renaming: Boolean,
    submit: { type: Function, required: true }
});
const emit = defineEmits(['close']);
const title = ref(props.initialTitle);
const saving = ref(false);
const error = ref('');
const valid = computed(() => {
    const name = title.value.trim();
    return name.length > 0 && name.length <= 48 && (!props.renaming || name !== props.initialTitle);
});

async function save() {
    if (!valid.value || saving.value) return;
    saving.value = true;
    error.value = '';
    try {
        await props.submit(title.value.trim());
        emit('close');
    } catch (cause) {
        error.value = cause?.message || '保存标题失败，请重试';
    } finally {
        saving.value = false;
    }
}
</script>

<style scoped>
:global(.workspace-title-dialog .ui-overlay__body) { padding-block-start: 4px; }
.ui-confirm-actions { margin-top: 20px; }
p { margin: 8px 0 0; color: var(--color-danger); font-size: 13px; }
</style>
