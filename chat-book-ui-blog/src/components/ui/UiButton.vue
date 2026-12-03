<template>
    <button class="ui-button" :class="{
        'is-primary': type === 'primary', 'is-danger': type === 'danger',
        'is-quiet': link || text || type === 'text', 'is-plain': plain, 'is-round': round,
        'ui-small': size === 'small', 'ui-large': size === 'large'
    }" :type="nativeType" :disabled="disabled || loading" :aria-busy="loading || undefined">
        <span v-if="loading" class="ui-spinner" aria-hidden="true"></span>
        <slot />
    </button>
</template>

<script setup>
defineProps({
    type: String,
    nativeType: { type: String, default: 'button' },
    size: String,
    disabled: Boolean,
    loading: Boolean,
    link: Boolean,
    text: Boolean,
    plain: Boolean,
    round: Boolean,
});
</script>
