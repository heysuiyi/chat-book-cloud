<template>
  <Teleport defer to="#workspace-fixed-content">
    <section class="panel workspace-filters" v-bind="$attrs">
      <slot />
    </section>
  </Teleport>
</template>

<script setup lang="ts">
defineOptions({ inheritAttrs: false });
</script>
