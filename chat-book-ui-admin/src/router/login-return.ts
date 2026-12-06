import type { Router } from "vue-router";

export function resolveAdminReturn(router: Router, next: unknown): string {
  if (typeof next !== "string" || !next.startsWith("/")) return "/dashboard";

  try {
    const path = decodeURIComponent(next.split(/[?#]/, 1)[0]);
    if (path.startsWith("//") || /[\\\x00-\x20\x7f]/.test(path)) return "/dashboard";

    const url = new URL(next, window.location.origin);
    if (url.origin !== window.location.origin || url.pathname.startsWith("//")) return "/dashboard";

    const target = router.resolve(url.pathname + url.search + url.hash);
    if (target.meta.requiresAuth) return target.fullPath;
  } catch {
    return "/dashboard";
  }

  return "/dashboard";
}
