<template>
    <Teleport to="body">
        <dialog ref="dialog" v-bind="$attrs" class="ui-overlay" :class="direction && `ui-overlay--${direction}`"
            :style="{ '--overlay-size': width || size }" :aria-labelledby="titleId"
            :data-unlocked="!lockScroll || undefined"
            @cancel.prevent="close()" @pointerdown="rememberPointerStart" @click.self="handleBackdropClick">
            <div class="ui-overlay__panel" v-if="!destroyOnClose || model">
                <header class="ui-overlay__header" :class="headerClass">
                    <h2 :id="titleId">{{ title }}</h2>
                    <button type="button" class="ui-close" aria-label="关闭" :disabled="!dismissible" @click="close()">×</button>
                </header>
                <div class="ui-overlay__body" :class="bodyClass"><slot /></div>
                <footer v-if="$slots.footer" class="ui-overlay__footer" :class="footerClass"><slot name="footer" /></footer>
            </div>
        </dialog>
    </Teleport>
</template>
<script setup>
import { onBeforeUnmount, onMounted, ref, useId, watch } from 'vue';

defineOptions({ inheritAttrs: false });
const props = defineProps({
    title: String,
    width: String,
    size: String,
    direction: String,
    headerClass: String,
    bodyClass: String,
    footerClass: String,
    destroyOnClose: Boolean,
    lockScroll: { type: Boolean, default: true },
    dismissible: { type: Boolean, default: true },
    closeOnClickModal: { type: Boolean, default: true },
});
const model = defineModel({ type: Boolean, default: false });
const emit = defineEmits(['close', 'closed', 'open', 'opened']);
const dialog = ref(null);
const titleId = useId();
let pointerStartedOnBackdrop = false;

function isBackdropPoint(event) {
    const { left, top, right, bottom } = dialog.value.getBoundingClientRect();
    return event.clientX < left || event.clientX > right || event.clientY < top || event.clientY > bottom;
}

function rememberPointerStart(event) {
    pointerStartedOnBackdrop = event.target === dialog.value && isBackdropPoint(event);
}

function handleBackdropClick(event) {
    if (props.closeOnClickModal && pointerStartedOnBackdrop && isBackdropPoint(event)) close();
    pointerStartedOnBackdrop = false;
}

function syncVisibility() {
    const element = dialog.value;
    if (!element) return;
    if (model.value && !element.open) {
        emit('open');
        element.showModal();
        emit('opened');
    } else if (!model.value && element.open) {
        emit('close');
        element.close();
        emit('closed');
    }
}

function close() {
    pointerStartedOnBackdrop = false;
    if (props.dismissible) model.value = false;
}
onMounted(syncVisibility);
watch(model, syncVisibility, { flush: 'post' });
onBeforeUnmount(() => { if (dialog.value?.open) dialog.value.close(); });
</script>
