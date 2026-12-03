<template>
    <button type="button" class="ui-dropdown-item" :disabled="disabled" @click="select?.(command)"><slot /></button>
</template>
<script setup>
import { inject } from 'vue';

defineProps({ command: [String, Number], disabled: Boolean });
const select = inject('selectDropdownCommand', null);
</script>
