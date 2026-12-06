<template>
  <dialog ref="dialog" class="dialog-panel moderation-review-dialog" :aria-labelledby="titleId" @cancel.prevent="close">
    <h2 :id="titleId">{{ revisionId ? "审核修订稿" : "复审原下架决定" }}《{{ article.title }}》</h2>
    <dl>
      <dt>下架原因</dt>
      <dd>{{ article.moderationReason || "未记录" }}</dd>
      <dt>{{ revisionId ? "作者修改说明" : "作者申诉说明" }}</dt>
      <dd>{{ revisionId ? article.moderationRevision?.submissionReason : article.moderationReview?.request }}</dd>
      <template v-if="revisionTitle">
        <dt>修订稿标题</dt><dd>{{ revisionTitle }}</dd>
        <dt>修订稿摘要</dt><dd>{{ revisionSummary || "无摘要" }}</dd>
      </template>
    </dl>
    <section :aria-label="revisionId ? '送审快照正文' : '被处置文章正文'" :aria-busy="loading">
      <h3>{{ revisionId ? "送审快照正文" : "被处置文章正文" }}</h3>
      <p v-if="loading" role="status">正在读取正文…</p>
      <div v-else-if="loadError" role="alert">
        {{ loadError }}
        <button class="inline-link" type="button" @click="loadContent">重试</button>
      </div>
      <div v-else-if="contentHtml" class="review-article-content" v-html="contentHtml"></div>
      <p v-else>文章没有正文。</p>
    </section>
    <label class="field">
      <span>审核说明（必填，将通知作者）</span>
      <textarea v-model="reason" rows="3" maxlength="500" required />
    </label>
    <p class="meta-line">
      {{ article.status === 2 ? (revisionId ? "通过后，仅公开当前送审快照。" : "解除下架后，已发布的文章将恢复公开。")
        : "解除下架后，文章仍保持作者当前的撤回或删除状态。" }}
    </p>
    <p v-if="decisionError" class="form-message error" role="alert">{{ decisionError }}</p>
    <div class="dialog-actions">
      <button class="panel-action-button" type="button" :disabled="submitting" @click="close">取消</button>
      <button class="panel-action-button" type="button" :disabled="!canDecide" @click="decide(false)">{{ revisionId ? "退回修订稿" : "维持下架" }}</button>
      <button class="panel-action-button primary" type="button" :disabled="!canDecide" @click="decide(true)">{{ revisionId ? "通过修订稿" : "解除下架" }}</button>
    </div>
  </dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, useId } from "vue";
import { BrowserApiError, decideModerationReview, decideModerationRevision, getModerationReviewContent,
  getModerationRevision } from "@/services/admin-api";
import { renderReviewContent } from "@/services/review-content";
import type { ContentArticle } from "@/types/admin";

const props = defineProps<{ article: ContentArticle & { moderationId: number }; revisionId?: number }>();
const emit = defineEmits<{ close: []; decided: [] }>();
const dialog = ref<HTMLDialogElement>();
const titleId = useId();
const loading = ref(true);
const loadError = ref("");
const contentHtml = ref("");
const revisionTitle = ref("");
const revisionSummary = ref("");
const reason = ref("");
const submitting = ref(false);
const decisionError = ref("");
const canDecide = computed(() => !loading.value && !loadError.value && !submitting.value && !!reason.value.trim());
let request: AbortController | undefined;

async function loadContent() {
  request?.abort();
  const current = new AbortController();
  request = current;
  loading.value = true;
  loadError.value = "";
  try {
    const { id, moderationId } = props.article;
    if (props.revisionId) {
      const revision = await getModerationRevision(id, moderationId, props.revisionId, current.signal);
      if (current.signal.aborted) return;
      revisionTitle.value = revision.title;
      revisionSummary.value = revision.summary;
      contentHtml.value = renderReviewContent(revision);
    } else {
      const content = await getModerationReviewContent(id, moderationId, current.signal);
      if (!current.signal.aborted) contentHtml.value = renderReviewContent(content);
    }
  } catch (error) {
    if (!current.signal.aborted) loadError.value = error instanceof BrowserApiError ? error.message : "正文读取失败。";
  } finally {
    if (!current.signal.aborted) loading.value = false;
  }
}

async function decide(approved: boolean) {
  if (!canDecide.value) return;
  submitting.value = true;
  decisionError.value = "";
  try {
    const { id, moderationId } = props.article;
    if (props.revisionId) {
      await decideModerationRevision(id, moderationId, props.revisionId, approved, reason.value.trim());
    } else {
      await decideModerationReview(id, moderationId, approved, reason.value.trim());
    }
    emit("decided");
  } catch (error) {
    decisionError.value = error instanceof BrowserApiError ? error.message : "复审提交失败，请重试。";
  } finally {
    submitting.value = false;
  }
}

function close() {
  if (!submitting.value) emit("close");
}

onMounted(() => {
  dialog.value?.showModal();
  void loadContent();
});
onBeforeUnmount(() => {
  request?.abort();
  dialog.value?.close();
});
</script>

<style scoped>
.moderation-review-dialog { width: min(720px, calc(100vw - 32px)); max-height: 85dvh; overflow: auto; }
.moderation-review-dialog > * + * { margin-top: 16px; }
.moderation-review-dialog dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 8px 16px; }
.moderation-review-dialog dd { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
