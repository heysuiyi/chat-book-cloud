export const ADMIN_TOKEN_KEY = "chat_book_admin_token";
export const ADMIN_REFRESH_TOKEN_KEY = "chat_book_admin_refresh_token";

export interface LoginVO {
  accessToken: string;
  refreshToken: string;
  expiresIn?: number;
}

type LoginResponse = Partial<LoginVO> | null | undefined;

export function normalizeLoginVO(payload: LoginResponse): LoginVO | null {
  if (!payload || typeof payload !== "object") {
    return null;
  }

  const accessToken = typeof payload.accessToken === "string" ? payload.accessToken.trim() : "";
  const refreshToken = typeof payload.refreshToken === "string" ? payload.refreshToken.trim() : "";
  if (!accessToken || !refreshToken) {
    return null;
  }

  return {
    accessToken,
    refreshToken,
    expiresIn: payload.expiresIn,
  };
}

function normalizeApiBase(baseUrl: string) {
  const normalized = baseUrl.replace(/\/$/, "");
  return normalized.endsWith("/api") ? normalized : `${normalized}/api`;
}

export function getBrowserApiBaseUrl() {
  const configuredBase =
    import.meta.env.VITE_API_BASE_URL?.trim() ||
    import.meta.env.NEXT_PUBLIC_API_BASE_URL?.trim() ||
    "";

  return configuredBase ? normalizeApiBase(configuredBase) : "/api";
}

function shouldRevokeSessionOnLogout() {
  return import.meta.env.VITE_AUTH_REVOKE_ON_LOGOUT?.trim() === "true";
}

export const readAccessToken = () => typeof window === "undefined" ? null : window.localStorage.getItem(ADMIN_TOKEN_KEY);
export const readRefreshToken = () => typeof window === "undefined" ? null : window.localStorage.getItem(ADMIN_REFRESH_TOKEN_KEY);

let revision = 0;
let observedToken: string | null = null;

// 登录、退出和其他标签页切换账号时更新版本，同一会话内的续期保留版本。
export function sessionRevision() {
  const token = readAccessToken();
  if (token !== observedToken) {
    observedToken = token;
    revision++;
  }
  return revision;
}

export function saveAdminSession(loginVO: LoginVO, renewal = false) {
  const normalized = normalizeLoginVO(loginVO);
  if (!normalized || typeof window === "undefined") return;
  window.localStorage.setItem(ADMIN_TOKEN_KEY, normalized.accessToken);
  window.localStorage.setItem(ADMIN_REFRESH_TOKEN_KEY, normalized.refreshToken);
  observedToken = normalized.accessToken;
  if (!renewal) revision++;
}

export function clearAdminSession() {
  if (typeof window === "undefined") return;
  window.localStorage.removeItem(ADMIN_TOKEN_KEY);
  window.localStorage.removeItem(ADMIN_REFRESH_TOKEN_KEY);
  observedToken = null;
  revision++;
}

export async function revokeAndClearSession(): Promise<void> {
  const refreshToken = readRefreshToken();
  clearAdminSession();
  if (!refreshToken || !shouldRevokeSessionOnLogout()) return;
  try {
    await fetch(`${getBrowserApiBaseUrl()}/user/account/logout`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ refreshToken }),
    });
  } catch (error) {
    console.warn("Logout revoke failed:", error);
  }
}
