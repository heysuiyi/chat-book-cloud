<template>
    <UiOverlay :model-value="true" title="新建工作区" width="400px"
        :dismissible="!saving" class="workspace-title-dialog" @update:model-value="emit('close')">
        <form @submit.prevent="save">
            <UiInput v-model="title" aria-label="工作区名称" placeholder="输入工作区名称" maxlength="48"
                autofocus autocomplete="off" :readonly="saving" :aria-invalid="!!error"
                @focus.once="$event.target.select()" @input="error = ''" />
            <p v-if="error" role="alert">{{ error }}</p>
            <div class="ui-confirm-actions">
                <UiButton :disabled="saving" @click="emit('close')">取消</UiButton>
                <UiButton type="primary" native-type="submit" :loading="saving" :disabled="!valid">
                    创建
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
    submit: { type: Function, required: true }
});
const emit = defineEmits(['close']);
const title = ref('');
const saving = ref(false);
const error = ref('');
const valid = computed(() => {
    const name = title.value.trim();
    return name.length > 0 && name.length <= 48;
});

async function save() {
    if (!valid.value || saving.value) return;
    saving.value = true;
    error.value = '';
    try {
        await props.submit(title.value.trim());
        emit('close');
    } catch (cause) {
        error.value = cause?.message || '创建工作区失败，请重试';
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
