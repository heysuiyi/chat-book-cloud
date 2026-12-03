<template>
  <main class="login-shell login-workspace">
    <div class="login-card">
      <div class="login-brand">
        <div class="login-brand-wordmark">
          <span class="workspace-mark" aria-hidden="true">C</span>
          <strong>Chat Book</strong>
        </div>

        <div class="login-brand-intro">
          <p class="login-brand-title">管理工作台</p>
          <p>内容审核、社区治理与网站统计</p>
        </div>

        <div class="login-art" aria-hidden="true">
          <span class="login-art-sheet login-art-sheet-back"></span>
          <span class="login-art-sheet login-art-sheet-front">
            <span class="login-art-bookmark"></span>
            <span class="login-art-rule"></span>
            <span class="login-art-rule"></span>
            <span class="login-art-rule"></span>
          </span>
        </div>
      </div>

      <section class="login-panel" aria-labelledby="admin-login-heading">
        <div class="login-panel-heading">
          <h1 id="admin-login-heading">管理员登录</h1>
          <p>使用你的管理员账号进入工作台。</p>
        </div>

        <p v-if="sessionNotice" class="login-notice" role="status">{{ sessionNotice }}</p>

        <form
          class="login-form"
          :aria-busy="submitting || checking"
          @submit.prevent="handleSubmit"
          @input="errorMessage = ''"
        >
          <div class="field">
            <label for="admin-username">用户名</label>
            <input
              id="admin-username"
              ref="usernameField"
              autocomplete="username"
              autocapitalize="none"
              :spellcheck="false"
              :disabled="submitting || checking"
              name="username"
              placeholder="输入用户名"
              required
            />
          </div>

          <div class="field">
            <label for="admin-password">密码</label>
            <div class="login-password-field">
              <input
                id="admin-password"
                autocomplete="current-password"
                :disabled="submitting || checking"
                name="password"
                placeholder="输入密码"
                :type="passwordVisible ? 'text' : 'password'"
                required
              />
              <button
                class="login-password-toggle"
                type="button"
                aria-controls="admin-password"
                :aria-label="passwordVisible ? '隐藏密码' : '显示密码'"
                :disabled="submitting || checking"
                @click="passwordVisible = !passwordVisible"
              >{{ passwordVisible ? "隐藏" : "显示" }}</button>
            </div>
          </div>

          <p v-if="errorMessage" class="login-notice login-notice-error" role="alert">{{ errorMessage }}</p>
          <p v-else-if="checking" class="meta-line" role="status">正在验证登录状态…</p>

          <button class="login-submit" :disabled="submitting || checking" type="submit">
            {{ submitting ? "登录中…" : "登录工作台" }}
          </button>
        </form>
      </section>
    </div>
  </main>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { BrowserApiError } from "@/services/admin-api";
import { normalizeNextPath } from "@/services/auth";
import { useAuthStore } from "@/stores/auth";

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();

const usernameField = ref<HTMLInputElement>();
const passwordVisible = ref(false);
const checking = ref(Boolean(authStore.token));
const submitting = ref(false);
const attempted = ref(false);
const errorMessage = ref("");

const nextPath = computed(() => normalizeNextPath(typeof route.query.next === "string" ? route.query.next : null));
const sessionNotice = computed(() => {
  if (attempted.value) return "";
  if (route.query.reason === "session-expired") return "登录已过期，请重新登录。";
  if (route.query.reason === "forbidden") return "请使用有管理权限的账号登录。";
  return "";
});

onMounted(async () => {
  if (!checking.value) return;

  try {
    await authStore.ensureSession();
    await router.replace(nextPath.value);
  } catch {
    // ensureSession clears an invalid session before the form becomes available.
  } finally {
    checking.value = false;
  }
});

async function handleSubmit(event: SubmitEvent) {
  if (submitting.value || checking.value || !(event.currentTarget instanceof HTMLFormElement)) return;

  const credentials = new FormData(event.currentTarget);
  const username = String(credentials.get("username") ?? "").trim();
  const password = String(credentials.get("password") ?? "");

  attempted.value = true;
  errorMessage.value = "";
  if (!username) {
    errorMessage.value = "请输入用户名。";
    usernameField.value?.focus();
    return;
  }

  passwordVisible.value = false;
  submitting.value = true;
  try {
    await authStore.login(username, password);
    await router.replace(nextPath.value);
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError ? error.message : "暂时无法登录，请稍后重试。";
  } finally {
    submitting.value = false;
  }
}
</script>
