<template>
    <UiAvatar :size="size" :src="profile ? profile.photo : fallbackSrc">
        {{ profile?.username?.slice(0, 1) || '我' }}
    </UiAvatar>
</template>

<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';

defineProps({
    profile: Object,
    size: Number,
    fallbackSrc: String
});
</script>
