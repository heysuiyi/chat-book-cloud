<template>
    <div class="ui-tabs">
        <div class="ui-tabs__header">
            <div role="tablist" class="ui-tabs__list" @keydown="move">
                <button v-for="tab in tabs" :id="`${id}-tab-${tab.name}`" :key="tab.name" type="button"
                    role="tab" :tabindex="model === tab.name ? 0 : -1" :aria-selected="model === tab.name"
                    :aria-controls="`${id}-panel-${tab.name}`" @click="model = tab.name">{{ tab.label }}</button>
            </div>
            <slot name="actions" />
        </div>
        <section v-for="tab in tabs" v-show="model === tab.name" :id="`${id}-panel-${tab.name}`" :key="tab.name"
            role="tabpanel" :aria-labelledby="`${id}-tab-${tab.name}`" tabindex="0">
            <slot :name="tab.name" />
        </section>
    </div>
</template>
<script setup>
import { useId } from 'vue';

const props = defineProps({ tabs: { type: Array, required: true } });
const model = defineModel({ type: String });
const id = useId();

function move(event) {
    const current = props.tabs.findIndex(tab => tab.name === model.value);
    const length = props.tabs.length;
    const positions = { ArrowLeft: (current + length - 1) % length, ArrowRight: (current + 1) % length, Home: 0, End: length - 1 };
    const tab = props.tabs[positions[event.key]];
    if (!tab) return;
    event.preventDefault();
    model.value = tab.name;
    document.getElementById(`${id}-tab-${tab.name}`)?.focus();
}
</script>
