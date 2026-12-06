import { bindingReady, type ModelDirectory } from "./model-directory";

export const channelStates = {
  ready: { label: "配置就绪", tone: "safe" },
  pending: { label: "待配置", tone: "warn" },
  disabled: { label: "已停用", tone: "neutral" },
} as const;

export function getChannelRows(directory: ModelDirectory) {
  const providers = new Map(directory.providers.map((provider) => [provider.id, provider]));
  const models = new Map(directory.models.map((model) => [model.id, model]));
  const bindingsByChannel = new Map<number, ModelDirectory["bindings"]>();

  for (const binding of directory.bindings) {
    const bindings = bindingsByChannel.get(binding.channelId);
    if (bindings) bindings.push(binding);
    else bindingsByChannel.set(binding.channelId, [binding]);
  }

  return directory.channels.map((channel) => {
    const provider = providers.get(channel.providerId);
    const bindings = bindingsByChannel.get(channel.id) ?? [];
    const enabled = channel.enabled && provider?.enabled === true;
    const readyCount = enabled ? bindings.filter((binding) => {
      const model = models.get(binding.modelId);
      return model?.enabled && model.providerId === channel.providerId && bindingReady(binding, channel);
    }).length : 0;
    const state = !enabled ? "disabled" : readyCount > 0 ? "ready" : "pending";

    return {
      channel,
      providerName: provider?.displayName ?? channel.providerId,
      state,
      bindingCount: bindings.length,
      readyCount,
      reason: !channel.enabled ? "渠道已停用"
        : !provider?.enabled ? "厂商未启用"
        : !channel.configured ? "缺少凭证"
        : !bindings.length ? "尚未绑定模型"
        : !readyCount ? "暂无就绪绑定"
        : "",
    } as const;
  });
}

export type ChannelRow = ReturnType<typeof getChannelRows>[number];
export type ChannelState = keyof typeof channelStates;
