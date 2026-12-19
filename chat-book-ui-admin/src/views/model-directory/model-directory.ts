export type Provider = { id: string; adapterCode: string; displayName: string; enabled: boolean };
export type Channel = {
  id: number;
  providerId: string;
  code: string;
  name: string;
  endpointRef: string;
  baseUrl: string | null;
  enabled: boolean;
  configured: boolean;
  connectionVersion: number;
  legacySourceVersion: number | null;
};
export type Model = {
  id: number;
  providerId: string;
  modelKey: string;
  displayName: string;
  preferredChannelId: number | null;
  enabled: boolean;
};
export type Binding = {
  channelId: number;
  modelId: number;
  upstreamModelId: string;
  enabled: boolean;
  metadata: { contextWindowTokens?: number | null } | null;
  verification: "CALL" | "CATALOG" | null;
  verifiedConnectionVersion: number | null;
  verifiedAt: string | null;
};
export type ModelDirectory = {
  state: { revision: number; managed: boolean; defaultProviderId: string | null };
  providers: Provider[];
  channels: Channel[];
  models: Model[];
  modelContextWindows: Record<number, number>;
  upstreamContextWindows: { channelId: number; upstreamModelId: string; contextWindowTokens: number }[];
  bindings: Binding[];
  defaults: { providerId: string; taskCode: string; modelId: number }[];
};
export type Discovery = {
  connectionVersion: number;
  models: { id: string; label: string; contextWindowTokens: number | null }[];
  lastSuccessAt: string | null;
  lastAttemptAt: string;
  lastError: string | null;
};
export type SubmitChange = (
  path: string,
  method: "POST" | "PUT",
  payload: object | undefined,
  success: string
) => Promise<boolean>;

export type DirectoryContext = {
  directory: ModelDirectory;
  provider: Provider;
  busy: boolean;
  error: string;
  submit: SubmitChange;
};

export const commentReadingTask = "comment_reading";

export const tasks = [
  { id: "chat", label: "聊天" },
  { id: "notebook", label: "笔记与计划" },
  { id: "generate", label: "首稿生成" },
  { id: "optimize", label: "改写与审稿" },
  { id: commentReadingTask, label: "评论 @AI" },
];

export const modelIdPattern = "[A-Za-z0-9][A-Za-z0-9._:\\/\\-]{0,127}";

export function catalogFresh(timestamp: string | null) {
  return !!timestamp && Date.now() - Date.parse(timestamp) < 7 * 24 * 60 * 60 * 1000;
}

export function verified(binding: Binding, channel: Channel) {
  if (!binding.verifiedAt || binding.verifiedConnectionVersion !== channel.connectionVersion)
    return false;
  return (
    binding.verification === "CALL" ||
    (binding.verification === "CATALOG" &&
      catalogFresh(binding.verifiedAt))
  );
}

export function verificationLabel(binding: Binding, channel: Channel) {
  if (!binding.verifiedAt || binding.verifiedConnectionVersion !== channel.connectionVersion)
    return "待验证";
  if (binding.verification === "CALL") return "调用通过";
  if (binding.verification === "CATALOG")
    return verified(binding, channel) ? "目录已验证" : "目录验证已过期";
  return "待验证";
}

export function bindingReady(binding: Binding, channel: Channel) {
  return (
    channel.enabled &&
    channel.configured &&
    binding.enabled &&
    binding.metadata != null &&
    verified(binding, channel)
  );
}

export function available(model: Model, directory: ModelDirectory) {
  if (
    !model.enabled ||
    !directory.providers.some((provider) => provider.id === model.providerId && provider.enabled)
  ) {
    return false;
  }
  const { channel, binding } = preferredRoute(model, directory);
  return Boolean(channel && binding && bindingReady(binding, channel));
}

export function taskDefaultId(directory: ModelDirectory, providerId: string, taskId: string) {
  const defaults = directory.defaults.filter((item) => item.providerId === providerId);
  const configured = defaults.find((item) => item.taskCode === taskId)?.modelId;
  return configured ?? (taskId === commentReadingTask
    ? defaults.find((item) => item.taskCode === "chat")?.modelId
    : undefined);
}

export function defaultsReady(providerId: string | null, directory: ModelDirectory) {
  return (
    providerId !== null &&
    tasks.every((task) => {
      const selection = taskDefaultId(directory, providerId, task.id);
      const model = directory.models.find((item) => item.id === selection);
      return model?.providerId === providerId && available(model, directory);
    })
  );
}

export function tasksUsing(directory: ModelDirectory, providerId: string, modelIds: number[]) {
  return tasks.filter((task) => {
    const id = taskDefaultId(directory, providerId, task.id);
    return id !== undefined && modelIds.includes(id);
  });
}

// 评论未单独指定模型时，替换聊天模型即可，保留两者的继承关系。
export function replacementDefaults(
  directory: ModelDirectory, providerId: string, modelIds: number[], replacementId: number | null
) {
  if (replacementId === null) return null;
  const affected = directory.defaults.filter(
    (item) => item.providerId === providerId && modelIds.includes(item.modelId)
  );
  return {
    providerId,
    models: Object.fromEntries(affected.map((item) => [item.taskCode, replacementId])),
  };
}

export function channelProgress(channel: Channel, bindings: Binding[]) {
  const bound = bindings.filter((item) => item.channelId === channel.id);
  const enabled = bound.filter((item) => item.enabled);
  const checked = enabled.filter((item) => verified(item, channel));
  const step = !channel.configured ? "credentials" : !bound.length ? "bind"
    : !enabled.length ? "binding" : !checked.length ? "verify"
    : !channel.enabled ? "enable" : "ready";
  return { step, total: bound.length, verified: checked.length } as const;
}

export function modelStatus(model: Model, directory: ModelDirectory) {
  if (!model.enabled) return { label: "未上架", tone: "neutral" };
  return available(model, directory)
    ? { label: "可调用", tone: "success" }
    : { label: "路由异常", tone: "warning" };
}

export function routeIssue(channel: Channel, binding?: Binding) {
  if (!channel.configured) return "缺少凭证";
  if (!binding) return "缺少绑定";
  if (!binding.enabled) return "绑定已停用";
  if (!verified(binding, channel)) return verificationLabel(binding, channel);
  if (!binding.metadata) return "需重新验证";
  if (!channel.enabled) return "渠道未启用";
  return "";
}

export function preferredRoute(model: Model, directory: ModelDirectory) {
  const channel = directory.channels.find(
    (item) => item.id === model.preferredChannelId && item.providerId === model.providerId
  );
  const binding = directory.bindings.find(
    (item) => item.modelId === model.id && item.channelId === channel?.id
  );
  return { channel, binding };
}
