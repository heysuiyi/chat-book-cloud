<template>
  <DirectoryDialog :title="title" :busy="busy" :error="error" @close="emit('close')">
    <form class="directory-form" @submit.prevent="disable">
      <template v-if="'code' in target">
        <p>停用后，{{ target.name }} 不再接受新的模型调用。</p>
        <p v-if="affected.length">以此为首选渠道的 {{ affected.map((item) => item.displayName).join("、") }}
          将保留上架状态，调用不会自动切换到其他渠道。</p>
      </template>
      <p v-else>下架后，{{ target.displayName }} 不再接受新的模型调用。已配置的渠道绑定会保留。</p>
      <template v-if="usedBy.length">
        <p class="directory-feedback" data-tone="warning">
          受影响的任务包括{{ usedBy.map((task) => task.label).join("、") }}。
        </p>
        <label v-if="replacements.length">为这些任务更换默认模型
          <select v-model="replacementId" :disabled="busy">
            <option :value="null">保留原设置，暂停受影响的默认调用</option>
            <option v-for="model in replacements" :key="model.id" :value="model.id">
              {{ model.displayName }} · {{ model.modelKey }}
            </option>
          </select>
        </label>
        <p v-else class="directory-muted">当前没有可替换的模型，受影响的默认调用将暂停。</p>
      </template>
      <footer class="directory-dialog-actions">
        <button type="button" class="directory-button" :disabled="busy" autofocus @click="emit('close')">取消</button>
        <button type="submit" class="directory-button" data-variant="danger" :disabled="busy">
          {{ 'code' in target ? '确认停用' : '确认下架' }}
        </button>
      </footer>
    </form>
  </DirectoryDialog>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import { available, tasksUsing, replacementDefaults, type Channel, type Model, type DirectoryContext } from "./model-directory";

const props = defineProps<DirectoryContext & { target: Model | Channel }>();
const emit = defineEmits<{ close: [] }>();
const replacementId = ref<number | null>(null);
const title = computed(() => "code" in props.target ? "停用渠道" : "下架模型");
const affected = computed(() => {
  const target = props.target;
  if ("modelKey" in target) return [target];
  return props.directory.models.filter((model) =>
    model.providerId === props.provider.id && model.enabled && model.preferredChannelId === target.id);
});
const ids = computed(() => affected.value.map((model) => model.id));
const usedBy = computed(() => tasksUsing(props.directory, props.provider.id, ids.value));
const replacements = computed(() => props.directory.models.filter((item) =>
  item.providerId === props.provider.id && !ids.value.includes(item.id) && available(item, props.directory)));

async function disable() {
  const path = "code" in props.target ? "channels" : "models";
  const replacement = replacementDefaults(props.directory, props.provider.id, ids.value, replacementId.value);
  if (await props.submit(`/${path}/${props.target.id}/status`, "PUT",
    { enabled: false, replacement }, path === "channels" ? "渠道已停用" : "模型已下架")) emit("close");
}
</script>
