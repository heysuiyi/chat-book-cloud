<template>
  <div class="directory-split">
    <DirectoryList label="渠道" placeholder="搜索渠道名称、编码或地址" :items="items" :busy="busy"
      :selected-id="selected?.id" @select="selectedId = $event" @create="openChannelForm()" />
    <section v-if="selected && progress" :key="selected.id" class="directory-detail">
      <header class="directory-bar directory-detail-header">
        <div>
          <div class="directory-inline">
            <h2>{{ selected.name }}</h2>
            <span class="directory-badge" :data-tone="selected.enabled ? 'success' : 'neutral'">{{ selected.enabled ? "已启用" : "已停用" }}</span>
          </div>
          <div class="directory-meta">
            <code>{{ selected.code }}</code>
            <span>{{ selected.baseUrl || (selected.endpointRef === defaultEndpointRef ? provider.displayName + " 默认地址" : selected.endpointRef) }}</span>
            <span>{{ selected.configured ? "已配置 API Key" : "缺少 API Key" }}</span>
          </div>
        </div>
        <div class="directory-inline">
          <button type="button" class="directory-button" :data-variant="!selected.configured ? 'primary' : undefined"
            :disabled="busy" @click="openChannelForm(selected)">{{ selected.configured ? "编辑渠道" : "配置凭证" }}</button>
          <button v-if="selected.enabled" class="directory-button" data-variant="danger" type="button" :disabled="busy"
            @click="confirming = true">停用渠道</button>
          <button v-else-if="progress.step === 'enable'" class="directory-button" data-variant="primary" type="button"
            :disabled="busy" @click="submit('/channels/' + selected.id + '/status', 'PUT', { enabled: true }, '渠道已启用')">启用渠道</button>
        </div>
      </header>
      <p v-if="progress.step !== 'ready'" class="directory-feedback" :data-tone="progress.step === 'enable' ? 'accent' : 'warning'">
        {{ guidance[progress.step] }}
      </p>
      <RouteBindings v-bind="props" :channel="selected"
        @open-model="emit('open-model', $event)" @open-defaults="emit('open-defaults')" />
      <DisableRouteDialog v-if="confirming" v-bind="props" :target="selected" @close="confirming = false" />
    </section>
    <div v-else class="directory-welcome">
      <h2>接入 {{ provider.displayName }} 的第一条渠道</h2>
      <p>填写服务地址和 API Key，绑定并验证至少一个上游模型后即可启用。</p>
      <button class="directory-button" type="button" data-variant="primary" :disabled="busy" @click="openChannelForm()">新增渠道</button>
    </div>

    <DirectoryDialog
      v-if="channelForm"
      :title="channelForm.id ? '编辑渠道' : '新增渠道'"
      :busy="busy"
      :error="error"
      @close="channelForm = null"
    >
      <form class="directory-form" @submit.prevent="saveChannel">
        <p class="directory-muted">{{ provider.displayName }} · {{ channelForm.id ? '修改连接后需要重新验证绑定。' : '新渠道默认停用，验证模型后即可启用。' }}</p>
        <label
          >渠道名称<input v-model.trim="channelForm.name" required autofocus :placeholder="provider.displayName + ' 主渠道'" maxlength="120" :disabled="busy"
        /></label>
        <div class="directory-field-action">
          <label for="channel-code">渠道编码</label>
          <div class="directory-input-action">
            <input
              id="channel-code"
              v-model.trim="channelForm.code"
              required
              pattern="[a-z0-9][a-z0-9\-]{0,47}"
              aria-describedby="channel-code-hint"
              :disabled="busy || !!channelForm.id"
            />
            <button
              v-if="!channelForm.id"
              class="directory-button"
              type="button"
              :disabled="busy"
              @click="channelForm.code = generateChannelCode()"
            >
              重新生成
            </button>
          </div>
          <small id="channel-code-hint">小写字母、数字和连字符，创建后固定。</small>
        </div>
        <label>
          上游 Base URL
          <select v-model="channelForm.endpointSource" :disabled="busy || channelForm.inUse">
            <option value="default">使用 {{ provider.displayName }} 默认地址</option>
            <option value="custom">使用自定义 URL</option>
            <option v-if="channelForm.endpointAlias" value="alias">
              保留现有地址别名（{{ channelForm.endpointAlias }}）
            </option>
          </select>
        </label>
        <label v-if="channelForm.endpointSource === 'custom'">
          自定义 Base URL
          <input
            v-model.trim="channelForm.baseUrl"
            type="url"
            placeholder="https://gateway.example.com"
            required
            maxlength="2048"
            :disabled="busy || channelForm.inUse"
          />
          <small>填写上游服务的 HTTP 或 HTTPS 基础地址。</small>
        </label>
        <label
          >API Key<input
            v-model="channelForm.apiKey"
            type="password"
            autocomplete="new-password" maxlength="4096" pattern="[!-~]+" title="请输入不含空格的可见 ASCII 字符"
            :disabled="busy || channelForm.clearApiKey || channelForm.inUse"
            :placeholder="channelForm.configured ? '留空保留现有凭证' : '输入渠道凭证'"
        /></label>
        <p v-if="channelForm.inUse" class="directory-muted">
          当前有模型使用此渠道。切换首选渠道或停用渠道后，可修改连接设置。
        </p>
        <label v-if="channelForm.configured" class="directory-checkbox"
          ><input v-model="channelForm.clearApiKey" type="checkbox" :disabled="busy" />{{
            channelForm.enabled ? "清除凭证并停用渠道" : "清除凭证"
          }}</label
        >
        <p v-if="channelForm.clearApiKey" class="directory-feedback" data-tone="warning">
          保存后将清除当前凭证，所有绑定都需要重新验证。{{ affectedTasks.length ? '会影响' + affectedTasks.map(task => task.label).join('、') + '。' : '' }}
        </p>
        <footer class="directory-dialog-actions">
          <button
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="channelForm = null"
          >
            取消
          </button>
          <button class="directory-button" :data-variant="channelForm.clearApiKey ? 'danger' : 'primary'" type="submit" :disabled="busy">
            {{ channelForm.clearApiKey ? '确认清除凭证' : '保存渠道' }}
          </button>
        </footer>
      </form>
    </DirectoryDialog>


  </div>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import DirectoryList from "./DirectoryList.vue";
import DisableRouteDialog from "./DisableRouteDialog.vue";
import RouteBindings from "./RouteBindings.vue";
import { available, channelProgress, tasksUsing, type Channel, type DirectoryContext } from "./model-directory";

const props = defineProps<DirectoryContext>();
const selectedId = defineModel<number | null>("selectedId", { required: true });
const emit = defineEmits<{ "open-model": [id: number]; "open-defaults": [] }>();
const defaultEndpointRef = "provider-default";
const channels = computed(() => props.directory.channels.filter((item) => item.providerId === props.provider.id));
const models = computed(() => props.directory.models.filter((item) => item.providerId === props.provider.id));
const selected = computed(() => channels.value.find((item) => item.id === selectedId.value) ?? channels.value[0]);
const progress = computed(() => selected.value && channelProgress(selected.value, props.directory.bindings));
const guidance = {
  credentials: "先配置 API Key，才能获取上游模型或发起调用测试。",
  bind: props.provider.adapterCode === "minimax" ? "手动填写上游模型 ID，再进行调用测试。" : "从上游目录选择模型，或手动填写上游模型 ID。",
  binding: "绑定均已停用。请编辑一个绑定并勾选「启用绑定」。",
  verify: props.provider.adapterCode === "minimax" ? "请对下方模型进行调用测试。" : "还没有通过验证的绑定。请对下方模型进行调用测试，或刷新上游目录核对。",
  enable: "绑定已验证。启用渠道后，即可把它设为首选渠道并上架模型。",
};
const items = computed(() => channels.value.map((channel) => {
  const { verified, total, step } = channelProgress(channel, props.directory.bindings);
  return {
    id: channel.id,
    title: channel.name,
    keywords: channel.code + " " + (channel.baseUrl ?? ""),
    subtitle: total ? `${verified} / ${total} 个绑定已验证` : "尚未绑定模型",
    label: !channel.configured ? "缺凭证" : channel.enabled ? "已启用" : "已停用",
    tone: step === "ready" ? "success" : channel.enabled || !channel.configured ? "warning" : "neutral",
  };
}));
const confirming = ref(false);
const channelForm = ref<{
  id?: number;
  name: string;
  code: string;
  endpointSource: "default" | "custom" | "alias";
  endpointAlias: string;
  baseUrl: string;
  apiKey: string;
  clearApiKey: boolean;
  configured: boolean;
  enabled: boolean;
  inUse: boolean;
} | null>(null);

const affectedTasks = computed(() => tasksUsing(props.directory, props.provider.id,
  models.value.filter((model) => model.preferredChannelId === channelForm.value?.id && model.enabled).map((item) => item.id)));

function generateChannelCode() {
  const bytes = crypto.getRandomValues(new Uint8Array(6));
  const suffix = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
  return `${props.provider.adapterCode}-${suffix}`;
}

function openChannelForm(channel?: Channel) {
  const endpointAlias =
    channel?.endpointRef && channel.endpointRef !== defaultEndpointRef ? channel.endpointRef : "";
  const baseUrl = channel?.baseUrl ?? "";
  channelForm.value = {
    id: channel?.id,
    name: channel?.name ?? "",
    code: channel?.code ?? generateChannelCode(),
    endpointSource: baseUrl ? "custom" : endpointAlias ? "alias" : "default",
    endpointAlias,
    baseUrl,
    apiKey: "",
    clearApiKey: false,
    configured: channel?.configured ?? false,
    enabled: channel?.enabled ?? false,
    inUse:
      !!channel &&
      models.value.some(
        (model) => model.preferredChannelId === channel.id && available(model, props.directory)
      ),
  };
}

async function saveChannel() {
  const form = channelForm.value;
  if (!form) return;
  const saved = await props.submit(
    form.id ? `/channels/${form.id}` : "/channels",
    form.id ? "PUT" : "POST",
    {
      providerId: props.provider.id,
      code: form.code,
      name: form.name,
      endpointRef: form.endpointSource === "alias" ? form.endpointAlias : defaultEndpointRef,
      baseUrl: form.endpointSource === "custom" ? form.baseUrl : null,
      apiKey: form.clearApiKey ? null : form.apiKey || null,
      clearApiKey: form.clearApiKey,
    },
    form.id ? "已保存渠道" : "已创建渠道"
  );
  if (!saved) return;
  selectedId.value = form.id ?? channels.value.find((channel) => channel.code === form.code)?.id ?? null;
  channelForm.value = null;
}


</script>
