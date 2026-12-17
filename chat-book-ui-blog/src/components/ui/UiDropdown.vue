<template>
    <div ref="root" class="ui-dropdown" @focusout="leave" @keydown.esc.stop="close(true)">
        <div ref="trigger" class="ui-dropdown__trigger" @click="toggle" @keydown.down.prevent="openMenu(true)">
            <slot />
        </div>
        <Teleport to="body">
            <div v-if="open" ref="menu" class="ui-dropdown__panel" :style="position"
                @focusout="leave" @keydown.esc.stop="close(true)" @keydown="move">
                <slot name="dropdown" />
            </div>
        </Teleport>
    </div>
</template>
<script setup>
import { nextTick, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue';

const props = defineProps({ placement: { type: String, default: 'bottom-start' } });
const emit = defineEmits(['command', 'open']);
const root = ref(null);
const trigger = ref(null);
const menu = ref(null);
const open = ref(false);
const position = ref({});
let triggerButton;

onMounted(() => {
    triggerButton = trigger.value.querySelector('button, a');
    triggerButton?.setAttribute('aria-expanded', 'false');
    document.addEventListener('pointerdown', outside);
    window.addEventListener('resize', updatePosition);
    window.addEventListener('scroll', updatePosition, true);
});
onBeforeUnmount(() => {
    document.removeEventListener('pointerdown', outside);
    window.removeEventListener('resize', updatePosition);
    window.removeEventListener('scroll', updatePosition, true);
});
watch(open, value => triggerButton?.setAttribute('aria-expanded', String(value)));

function close(restoreFocus = false) {
    if (!open.value) return;
    open.value = false;
    if (restoreFocus) triggerButton?.focus();
}

function contains(target) {
    return root.value?.contains(target) || menu.value?.contains(target);
}

function outside(event) {
    if (!contains(event.target)) close();
}

function leave(event) {
    if (event.relatedTarget && !contains(event.relatedTarget)) close();
}

function updatePosition() {
    if (!menu.value || !trigger.value) return;
    const anchor = trigger.value.getBoundingClientRect();
    const { width, height } = menu.value.getBoundingClientRect();
    const gap = 4;
    const rightAligned = props.placement === 'right-end';
    const left = rightAligned ? anchor.right + gap : props.placement === 'bottom-end' ? anchor.right - width : anchor.left;
    const fitsAbove = anchor.top >= height + 2 * gap;
    const openAbove = props.placement === 'top-start' && fitsAbove;
    let top = rightAligned ? anchor.bottom - height : anchor.bottom + gap;
    if (openAbove) top = anchor.top - height - gap;
    position.value = {
        left: `${Math.max(gap, Math.min(left, window.innerWidth - width - gap))}px`,
        top: `${Math.max(gap, Math.min(top, window.innerHeight - height - gap))}px`,
    };
}

function items() {
    return [...(menu.value?.querySelectorAll('button:not(:disabled), a[href]') ?? [])];
}

function move(event) {
    const direction = event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0;
    const choices = items();
    if (!direction || !choices.length) return;
    event.preventDefault();
    const current = choices.indexOf(document.activeElement);
    choices[(current + direction + choices.length) % choices.length].focus();
}

async function openMenu(focusItem) {
    if (open.value && !focusItem) return;
    if (!open.value) emit('open');
    open.value = true;
    await nextTick();
    updatePosition();
    if (focusItem && open.value) items()[0]?.focus({ preventScroll: true });
}

function toggle(event) {
    triggerButton?.focus();
    if (open.value) close();
    else openMenu(event.detail === 0);
}

provide('selectDropdownCommand', command => {
    close(true);
    if (command !== undefined) emit('command', command);
});
</script>
