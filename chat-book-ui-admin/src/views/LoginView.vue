<template>
  <div class="login-shell login-workspace">
    <section class="login-panel">
      <div class="login-panel-head">
        <span class="workspace-mark" aria-hidden="true">C</span>
        <div>
          <h1>Chat Book 管理工作台</h1>
        </div>
      </div>

      <form class="login-form" @submit.prevent="handleSubmit">
        <label class="field">
          <span>用户名</span>
          <input
            v-model="username"
            autocomplete="username"
            :disabled="submitting || checking"
            name="username"
            placeholder="请输入管理员用户名"
          />
        </label>

        <label class="field">
          <span>密码</span>
          <input
            v-model="password"
            autocomplete="current-password"
            :disabled="submitting || checking"
            name="password"
            placeholder="请输入密码"
            type="password"
          />
        </label>

        <p v-if="errorMessage" class="form-message error">{{ errorMessage }}</p>
        <p v-else-if="checking" class="form-message">正在校验现有登录态...</p>

        <button
          class="login-submit"
          :disabled="submitting || checking || !username.trim() || !password"
          type="submit"
        >
          {{ submitting ? "登录中..." : "登录" }}
        </button>
      </form>
    </section>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { BrowserApiError } from "@/services/admin-api";
import { normalizeNextPath } from "@/services/auth";
import { useAuthStore } from "@/stores/auth";

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();

const username = ref("");
const password = ref("");
const checking = ref(true);
const submitting = ref(false);
const errorMessage = ref("");

function getReasonMessage(reason: string | null) {
  if (reason === "session-expired") {
    return "登录态已失效，请重新登录。";
  }

  if (reason === "forbidden") {
    return "当前账号没有后台访问权限。";
  }

  return "";
}

const safeNextPath = normalizeNextPath(typeof route.query.next === "string" ? route.query.next : null);
errorMessage.value = getReasonMessage(typeof route.query.reason === "string" ? route.query.reason : null);

onMounted(async () => {
  if (!authStore.token) {
    checking.value = false;
    return;
  }

  try {
    await authStore.ensureSession();
    router.replace(safeNextPath);
  } catch {
    // ensureSession 已在失败分支中清理会话，这里避免重复触发 logout。
  } finally {
    checking.value = false;
  }
});

async function handleSubmit() {
  submitting.value = true;
  errorMessage.value = "";

  try {
    await authStore.login(username.value.trim(), password.value);
    router.replace(safeNextPath);
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError
        ? error.message
        : "登录失败，请检查网关地址、账号或密码。";
  } finally {
    submitting.value = false;
  }
}
</script>
