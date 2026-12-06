<template>
  <section class="page-shell" aria-labelledby="workspace-page-title">
    <Teleport defer to="#workspace-actions">
      <button class="panel-action-button" type="button" :disabled="loading" @click="loadDirectory">
        {{ loading ? "刷新中…" : "刷新数据" }}
      </button>
    </Teleport>

    <RequestStatePanel v-if="error && !directory" state="error" title="模型渠道数据加载失败"
      :description="error" @retry="loadDirectory" />
    <RequestStatePanel v-else-if="!directory" state="loading" title="正在读取模型渠道…" />

    <template v-else>
      <p v-if="error" class="form-message error" role="alert">{{ error }}。当前显示上次读取的数据。</p>
      <section class="panel" aria-labelledby="channel-state-heading">
        <div class="panel-header">
          <div>
            <h2 id="channel-state-heading">渠道配置分布</h2>
            <p class="meta-line">数据来自模型目录。已启用且至少有一个就绪模型绑定的渠道，计为配置就绪。</p>
          </div>
          <RouterLink class="inline-link" to="/agent-models">进入模型管理 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <div class="channel-filters">
          <label class="field">
            <span>厂商</span>
            <select v-model="providerId">
              <option value="">全部厂商</option>
              <option v-for="provider in directory.providers" :key="provider.id" :value="provider.id">
                {{ provider.displayName }}
              </option>
            </select>
          </label>
        </div>
        <ModelChannelSummary :rows="rows" />
      </section>

      <section v-if="rows.length" class="panel" aria-labelledby="channel-table-heading">
        <h2 id="channel-table-heading">渠道明细 <span class="meta-line">· {{ rows.length }} 条</span></h2>
        <div class="table-wrap" tabindex="0" role="region" aria-labelledby="channel-table-heading">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col">渠道</th>
                <th scope="col">厂商</th>
                <th scope="col">配置状态</th>
                <th scope="col">就绪绑定 / 全部绑定</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in rows" :key="row.channel.id">
                <td><div class="title-cell"><strong>{{ row.channel.name }}</strong><span>{{ row.channel.code }}</span></div></td>
                <td>{{ row.providerName }}</td>
                <td>
                  <span class="pill" :class="'pill-' + channelStates[row.state].tone">{{ channelStates[row.state].label }}</span>
                  <p v-if="row.reason" class="meta-line">{{ row.reason }}</p>
                </td>
                <td>{{ row.readyCount }} / {{ row.bindingCount }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { RouterLink } from "vue-router";
import ModelChannelSummary from "@/components/dashboard/ModelChannelSummary.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { requestModelDirectory } from "@/services/admin-api";
import type { ModelDirectory } from "./model-directory/model-directory";
import { channelStates, getChannelRows } from "./model-directory/model-channel-stats";

const directory = ref<ModelDirectory>();
const providerId = ref("");
const loading = ref(false);
const error = ref("");
const channelRows = computed(() => directory.value ? getChannelRows(directory.value) : []);
const rows = computed(() => providerId.value
  ? channelRows.value.filter((row) => row.channel.providerId === providerId.value)
  : channelRows.value);

async function loadDirectory() {
  if (loading.value) return;
  loading.value = true;
  error.value = "";
  try {
    directory.value = await requestModelDirectory<ModelDirectory>();
    if (!directory.value.providers.some((provider) => provider.id === providerId.value)) providerId.value = "";
  } catch {
    error.value = "暂时无法读取模型目录，请稍后重试";
  } finally {
    loading.value = false;
  }
}

onMounted(loadDirectory);
</script>

<style scoped>
.channel-filters { max-width: 18rem; }
</style>
