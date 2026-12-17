<template>
    <form class="profile-edit" :aria-busy="busy" @submit.prevent="save">
        <fieldset :disabled="busy">
            <div class="profile-edit__avatar">
                <UiAvatar :size="64" :src="form.photo" alt="头像预览">{{ form.username?.slice(0, 1) || '我' }}</UiAvatar>
                <div>
                    <UiUpload :accept="imageTypes.join(',')" :http-request="upload" :before-upload="validateAvatar">
                        <Camera aria-hidden="true" />{{ pending === 'upload' ? '上传中…' : '更换头像' }}
                    </UiUpload>
                    <p>支持 JPG、PNG、GIF，文件小于 10 MB</p>
                </div>
            </div>
            <div class="ui-form-item">
                <label for="profile-username">用户名</label>
                <UiInput id="profile-username" v-model="form.username" placeholder="请输入用户名" size="large" required />
            </div>
            <div class="ui-form-item">
                <label for="profile-bio">个人简介</label>
                <UiInput id="profile-bio" v-model="form.profile" type="textarea" :rows="4"
                    placeholder="写一句话介绍自己" resize="none" />
            </div>
        </fieldset>
        <p v-if="error" role="alert">{{ error }}</p>
        <div class="profile-edit__actions">
            <UiButton round :disabled="busy" @click="$emit('cancel')">取消</UiButton>
            <UiButton round type="primary" native-type="submit" :loading="pending === 'save'" :disabled="busy">保存修改</UiButton>
        </div>
    </form>
</template>

<script setup>
import { computed, reactive, ref } from 'vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiUpload from '@/components/ui/UiUpload.vue';
import { Camera } from '@/components/ui/icons.js';
import { notify } from '@/utils/feedback.js';
import { updateUser, uploadAvatar } from './_domain/user.js';

const props = defineProps({ user: { type: Object, required: true } });
const emit = defineEmits(['saved', 'cancel']);
const form = reactive({
    username: props.user.username ?? '',
    photo: props.user.photo,
    profile: props.user.profile ?? ''
});
const pending = ref('');
const busy = computed(() => Boolean(pending.value));
const error = ref('');
const imageTypes = ['image/jpeg', 'image/png', 'image/gif'];
defineExpose({ busy });

function validateAvatar(file) {
    if (busy.value) return false;
    if (!imageTypes.includes(file.type)) {
        error.value = '请选择 JPG、PNG 或 GIF 图片';
        return false;
    }
    if (file.size >= 10 * 1024 * 1024) {
        error.value = '头像文件需小于 10 MB';
        return false;
    }
    return true;
}

async function upload({ file }) {
    pending.value = 'upload';
    error.value = '';
    try {
        const { url } = await uploadAvatar(file);
        if (!url) throw new Error('Missing avatar URL');
        form.photo = url;
    } catch {
        error.value = '头像上传失败，请重试';
    } finally {
        pending.value = '';
    }
}

async function save() {
    if (busy.value) return;
    const changes = { ...form, username: form.username.trim() };
    if (!changes.username) {
        error.value = '用户名不能为空';
        return;
    }
    error.value = '';
    pending.value = 'save';
    try {
        await updateUser(changes);
        emit('saved', changes);
        notify.success('保存成功');
    } catch {
        error.value = '保存失败，请重试';
    } finally {
        pending.value = '';
    }
}
</script>
