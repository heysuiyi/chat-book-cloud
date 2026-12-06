import { onScopeDispose, ref, shallowRef } from "vue";

export function useDashboardRequest<T>(fetchData: (signal: AbortSignal) => Promise<T>) {
  const data = shallowRef<T>();
  const state = ref<"idle" | "loading" | "success" | "error">("idle");
  let active: AbortController | undefined;

  async function reload() {
    active?.abort();
    const controller = new AbortController();
    active = controller;
    data.value = undefined;
    state.value = "loading";

    try {
      const result = await fetchData(controller.signal);
      if (controller.signal.aborted) return;
      data.value = result;
      state.value = "success";
    } catch {
      if (!controller.signal.aborted) state.value = "error";
    } finally {
      if (active === controller) active = undefined;
    }
  }

  onScopeDispose(() => active?.abort());
  return { data, state, reload };
}
