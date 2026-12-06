import { computed, readonly, ref } from "vue";

export type ConfirmDialogTone = "primary" | "warning" | "danger";

export type ConfirmDialogOptions = {
  title: string;
  description?: string;
  note?: string;
  confirmText?: string;
  cancelText?: string;
  badge?: string;
  tone?: ConfirmDialogTone;
};

type ConfirmDialogRequest = {
  title: string;
  description: string;
  note: string;
  confirmText: string;
  cancelText: string;
  badge: string;
  tone: ConfirmDialogTone;
  reasonLabel?: string;
  resolve: (value: string | null) => void;
};

const activeRequest = ref<ConfirmDialogRequest | null>(null);
const pendingQueue: ConfirmDialogRequest[] = [];

function getDefaultBadge(tone: ConfirmDialogTone) {
  if (tone === "danger") return "Sensitive Action";
  if (tone === "warning") return "Please Confirm";
  return "Confirm Action";
}

function normalizeRequest(
  options: ConfirmDialogOptions,
  resolve: (value: string | null) => void
): ConfirmDialogRequest {
  const tone = options.tone ?? "primary";

  return {
    title: options.title,
    description: options.description ?? "",
    note: options.note ?? "",
    confirmText: options.confirmText ?? "确认",
    cancelText: options.cancelText ?? "取消",
    badge: options.badge ?? getDefaultBadge(tone),
    tone,
    resolve,
  };
}

function showNextRequest() {
  if (activeRequest.value || pendingQueue.length === 0) return;
  activeRequest.value = pendingQueue.shift() ?? null;
}

function settleActiveRequest(value: string | null) {
  const currentRequest = activeRequest.value;
  if (!currentRequest) return;

  activeRequest.value = pendingQueue.shift() ?? null;
  currentRequest.resolve(value);
}

export function confirmAction(options: ConfirmDialogOptions) {
  return new Promise<boolean>((resolve) => {
    pendingQueue.push(normalizeRequest(options, (value) => resolve(value !== null)));
    showNextRequest();
  });
}

export function confirmWithReason(options: ConfirmDialogOptions & { reasonLabel: string }) {
  return new Promise<string | null>((resolve) => {
    pendingQueue.push({ ...normalizeRequest(options, resolve), reasonLabel: options.reasonLabel });
    showNextRequest();
  });
}

export function useConfirmDialog() {
  return {
    activeRequest: readonly(activeRequest),
    isOpen: computed(() => activeRequest.value !== null),
    acceptConfirm: (reason = "") => settleActiveRequest(reason),
    cancelConfirm: () => settleActiveRequest(null),
  };
}
