import assert from "node:assert/strict";
import { after, beforeEach, test } from "node:test";
import { resolve } from "node:path";
import { createPinia } from "pinia";
import { createServer } from "vite";

const vite = await createServer({
  configFile: false,
  envFile: false,
  optimizeDeps: { noDiscovery: true },
  define: { "import.meta.env.VITE_AUTH_REVOKE_ON_LOGOUT": '"true"' },
  resolve: { alias: { "@": resolve("src") } },
  server: { middlewareMode: true, hmr: false, watch: null },
});
const auth = await vite.ssrLoadModule("/src/services/auth.ts");
const api = await vite.ssrLoadModule("/src/services/admin-api.ts");
const { useAuthStore } = await vite.ssrLoadModule("/src/stores/auth.ts");
const originalFetch = globalThis.fetch;
const tokens = (id) => ({ accessToken: id, refreshToken: id + "-refresh" });
const user = (id) => ({ role: "admin", id });
const ok = (data) => Response.json({ code: 200, data });
const expired = () => Response.json({ code: 401 }, { status: 401 });
let store;

beforeEach(() => {
  const values = new Map();
  globalThis.window = {
    localStorage: {
      getItem: (key) => values.get(key) ?? null,
      setItem: (key, value) => values.set(key, value),
      removeItem: (key) => values.delete(key),
    },
    location: { pathname: "/login" },
  };
  store = useAuthStore(createPinia());
  auth.saveAdminSession(tokens("first"));
});

after(async () => {
  globalThis.fetch = originalFetch;
  delete globalThis.window;
  await vite.close();
});

test("a delayed refresh cannot replace a later login", async () => {
  const refresh = Promise.withResolvers();
  const started = Promise.withResolvers();
  globalThis.fetch = async (path) => {
    if (!path.endsWith("/refresh")) return expired();
    started.resolve();
    return refresh.promise;
  };
  const pending = store.ensureSession();
  await started.promise;
  auth.saveAdminSession(tokens("second"));
  refresh.resolve(ok(tokens("obsolete")));
  await assert.rejects(pending);
  assert.equal(auth.readAccessToken(), "second");
  assert.equal(auth.readRefreshToken(), "second-refresh");
});

test("login checks the returned account role and clears a non-admin session", async () => {
  globalThis.fetch = async (path) => path.endsWith("/password")
    ? ok(tokens("reader"))
    : ok({ id: 3, role: "user" });
  await assert.rejects(store.login("reader", "example"), { status: 403 });
  assert.equal(store.user, null);
  assert.equal(auth.readAccessToken(), null);
  assert.equal(store.loading, false);
});

test("a token change in another tab invalidates the cached administrator", async () => {
  globalThis.fetch = async () => ok(user(1));
  await store.ensureSession();
  window.localStorage.setItem(auth.ADMIN_TOKEN_KEY, "second");
  globalThis.fetch = async () => ok(user(2));
  assert.equal((await store.ensureSession()).id, 2);
});

test("an old 401 cannot replay a request with a different account", async () => {
  const first = Promise.withResolvers();
  let calls = 0;
  globalThis.fetch = () => ++calls === 1 ? first.promise : ok(user(2));
  const request = api.getCurrentAdminUser();
  auth.saveAdminSession(tokens("second"));
  first.resolve(expired());
  await assert.rejects(request);
  assert.equal(calls, 1);
  assert.equal(auth.readAccessToken(), "second");
});

test("an old profile response cannot overwrite the next login", async () => {
  const first = Promise.withResolvers();
  globalThis.fetch = () => first.promise;
  const pending = store.ensureSession();
  auth.saveAdminSession(tokens("second"));
  globalThis.fetch = async () => ok(user(2));
  await store.ensureSession(true);
  first.resolve(ok(user(1)));
  await assert.rejects(pending);
  assert.equal(store.user.id, 2);
  assert.equal(auth.readAccessToken(), "second");
});

test("logout clears credentials immediately and leaves a subsequent login intact", async () => {
  const revoke = Promise.withResolvers();
  globalThis.fetch = () => revoke.promise;
  const pending = store.logout();
  const beforeLogin = auth.readAccessToken();
  auth.saveAdminSession(tokens("second"));
  revoke.resolve(ok(true));
  await pending;
  assert.equal(beforeLogin, null);
  assert.equal(auth.readAccessToken(), "second");
});

test("HTTP and application 401 responses share one renewal and retry once", async () => {
  let attempts = 0, renewals = 0;
  globalThis.fetch = async (path, init) => {
    if (path.endsWith("/refresh")) {
      renewals++;
      return ok(tokens("renewed"));
    }
    attempts++;
    if (attempts === 1) return expired();
    if (attempts === 2) return Response.json({ code: 401 });
    assert.equal(init.headers.get("Authorization"), "Bearer renewed");
    return ok(user(1));
  };
  const result = await Promise.all([api.getCurrentAdminUser(), api.getCurrentAdminUser()]);
  assert.equal(result.length, 2);
  assert.equal(renewals, 1);
  assert.equal(attempts, 4);
});
