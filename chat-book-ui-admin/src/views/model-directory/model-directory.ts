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
  metadata?: { contextWindowTokens?: number | null } | null;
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
  models: { id: string; label: string; contextWindowTokens: number }[];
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

export const commentReadingTask = "comment_reading";

export const tasks = [
  { id: "chat", label: "聊天" },
  { id: "notebook", label: "笔记与计划" },
  { id: "generate", label: "首稿生成" },
  { id: "optimize", label: "改写与审稿" },
  { id: commentReadingTask, label: "评论 @AI" },
];

export const modelIdPattern = "[A-Za-z0-9][A-Za-z0-9._:\\/\\-]{0,127}";

export function verified(binding: Binding, channel: Channel) {
  if (!binding.verifiedAt || binding.verifiedConnectionVersion !== channel.connectionVersion)
    return false;
  return (
    binding.verification === "CALL" ||
    (binding.verification === "CATALOG" &&
      Date.now() - new Date(binding.verifiedAt).getTime() < 7 * 24 * 60 * 60 * 1000)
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
    binding.metadata !== null &&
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
  const channel = directory.channels.find(
    (item) => item.id === model.preferredChannelId && item.providerId === model.providerId
  );
  const binding = directory.bindings.find(
    (item) => item.modelId === model.id && item.channelId === channel?.id
  );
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
      return model !== undefined && available(model, directory);
    })
  );
}
