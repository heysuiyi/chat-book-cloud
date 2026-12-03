<template>
    <select v-if="!searchable" v-bind="$attrs" class="ui-select"
        :value="selectedIndex" @change="chooseNative">
        <option v-if="placeholder" value="" :disabled="!clearable">{{ placeholder }}</option>
        <option v-for="(option, index) in options" :key="option.value" :value="index">{{ option.label }}</option>
    </select>

    <div v-else class="ui-select-remote" :class="$attrs.class" :style="$attrs.style"
        @focusout="handleFocusOut" @keydown.esc.stop="close">
        <div class="ui-select__wrapper" :class="{ 'is-focused': open }">
            <span v-for="value in selected" v-show="multiple" :key="value" class="ui-select__chip">
                {{ value }}
                <button type="button" class="ui-close" :aria-label="`移除 ${value}`" @click="remove(value)">×</button>
            </span>
            <input ref="input" :aria-label="$attrs['aria-label']" role="combobox" aria-autocomplete="list" :aria-expanded="open"
                :aria-controls="open ? listId : undefined" :aria-activedescendant="activeId"
                :placeholder="!multiple && model ? String(model) : placeholder" :value="query"
                @focus="show" @click="show" @input="search($event.target.value)"
                @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" @keydown.enter.prevent="chooseActive" />
            <button v-if="clearable && model" type="button" class="ui-close" aria-label="清空筛选" @click="clear">×</button>
        </div>

        <ul v-if="open" :id="listId" class="ui-select__options" role="listbox"
            :aria-multiselectable="multiple || undefined">
            <li v-for="(option, index) in choices" :id="`${listId}-${index}`" :key="option.value"
                class="ui-select__option" :class="{ 'is-active': activeIndex === index }"
                role="option" :aria-selected="selected.includes(option.value)"
                @pointerdown.prevent @click="choose(option.value)">
                {{ option.label }}
            </li>
            <li v-if="!choices.length" role="presentation" class="ui-select__status">
                {{ loading ? '加载中…' : noDataText }}
            </li>
        </ul>
    </div>
</template>
<script setup>
import { computed, nextTick, ref, useId } from 'vue';

defineOptions({ inheritAttrs: false });
const props = defineProps({
    options: { type: Array, default: () => [] },
    searchable: Boolean,
    placeholder: String,
    multiple: Boolean,
    clearable: Boolean,
    allowCreate: Boolean,
    multipleLimit: { type: Number, default: Infinity },
    loading: Boolean,
    noDataText: { type: String, default: '暂无选项' },
});
const model = defineModel();
const emit = defineEmits(['search', 'visible-change']);
const input = ref(null);
const query = ref('');
const open = ref(false);
const activeIndex = ref(-1);
const listId = useId();
const selected = computed(() => props.multiple ? model.value ?? [] : model.value == null ? [] : [model.value]);
const selectedIndex = computed(() => {
    const index = props.options.findIndex(option => option.value === model.value);
    return index === -1 ? '' : index;
});
const choices = computed(() => {
    const value = query.value.trim().replace(/\s+/g, ' ');
    if (!props.allowCreate || !value || props.options.some(option => option.value === value)) return props.options;
    return [{ value, label: `添加“${value}”` }, ...props.options];
});
const activeId = computed(() => open.value && choices.value[activeIndex.value] ? `${listId}-${activeIndex.value}` : undefined);

function chooseNative(event) {
    const { value } = event.target;
    model.value = value === '' ? '' : props.options[Number(value)]?.value;
}

function show() {
    if (open.value) return;
    open.value = true;
    emit('visible-change', true);
}

function close() {
    if (!open.value) return;
    open.value = false;
    query.value = '';
    activeIndex.value = -1;
    emit('visible-change', false);
}

function handleFocusOut(event) {
    if (!event.currentTarget.contains(event.relatedTarget)) close();
}

function search(value) {
    show();
    query.value = value;
    activeIndex.value = -1;
    emit('search', value);
}

function move(delta) {
    show();
    if (!choices.value.length) return;
    const start = activeIndex.value < 0 && delta < 0 ? 0 : activeIndex.value;
    activeIndex.value = (start + delta + choices.value.length) % choices.value.length;
    nextTick(() => document.getElementById(activeId.value)?.scrollIntoView?.({ block: 'nearest' }));
}

function chooseActive() {
    if (!open.value) return show();
    const option = choices.value[Math.max(0, activeIndex.value)];
    if (option) choose(option.value);
}

function choose(value) {
    if (!props.multiple) {
        model.value = value;
        close();
        return;
    }
    if (selected.value.includes(value)) {
        remove(value);
    } else if (selected.value.length < props.multipleLimit) {
        model.value = [...selected.value, value];
    }
    search('');
}

function remove(value) {
    model.value = selected.value.filter(item => item !== value);
    input.value?.focus();
}

function clear() {
    model.value = '';
    input.value?.focus();
    search('');
}
</script>
