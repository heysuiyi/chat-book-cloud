<template>
    <div v-if="type === 'textarea'" class="ui-input ui-textarea" :class="$attrs.class" :style="$attrs.style">
        <textarea v-bind="inputAttrs()" v-model="model" class="ui-textarea__inner"
            :rows="autosize?.minRows ?? rows" :style="textareaStyle"
            @input="$emit('input', $event.target.value)" @change="$emit('change', $event.target.value)" />
    </div>
    <div v-else class="ui-input" :class="[$attrs.class, { 'ui-small': size === 'small', 'ui-large': size === 'large' }]" :style="$attrs.style">
        <div class="ui-input__wrapper">
            <span v-if="$slots.prefix" class="ui-input__prefix" aria-hidden="true"><slot name="prefix" /></span>
            <input ref="input" v-bind="inputAttrs()" v-model="model" :type="type || 'text'"
                @input="$emit('input', $event.target.value)" @change="$emit('change', $event.target.value)" />
            <button v-if="clearable && model" type="button" class="ui-close" aria-label="清空" @click="clear">×</button>
        </div>
        <div v-if="$slots.append" class="ui-input__append"><slot name="append" /></div>
    </div>
</template>

<script setup>
import { computed, ref, useAttrs } from 'vue';

defineOptions({ inheritAttrs: false });
const props = defineProps({
    type: String,
    size: String,
    rows: { type: Number, default: 2 },
    resize: String,
    autosize: Object,
    clearable: Boolean,
});
const model = defineModel({ default: '' });
const emit = defineEmits(['input', 'clear', 'change']);
const input = ref(null);
const attrs = useAttrs();
const textareaStyle = computed(() => ({
    resize: props.resize,
    fieldSizing: props.autosize ? 'content' : undefined,
    minBlockSize: props.autosize ? `calc(${props.autosize.minRows} * 1.5em + 1rem)` : undefined,
    maxBlockSize: props.autosize ? `calc(${props.autosize.maxRows} * 1.5em + 1rem)` : undefined,
}));

function inputAttrs() {
    const { class: className, style, ...nativeAttrs } = attrs;
    return nativeAttrs;
}

function clear() {
    model.value = '';
    emit('input', '');
    emit('change', '');
    emit('clear');
    input.value?.focus();
}
</script>
