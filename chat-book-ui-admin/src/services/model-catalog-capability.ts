/**
 * Prefer the backend's capability when provided. Older configuration responses
 * omit it, so infer support for the three known model-list APIs by vendor ID.
 */
export function supportsModelCatalog(provider?: { id: string; dynamicCatalog?: boolean }) {
  if (!provider) return false;
  if (typeof provider.dynamicCatalog === "boolean") return provider.dynamicCatalog;
  return ["deepseek", "openai", "anthropic", "codex"].includes(provider.id.trim().toLowerCase());
}
