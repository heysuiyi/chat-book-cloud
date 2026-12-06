<template>
    <div class="management-status">
        <strong>{{ article.moderationId ? '治理下架' : statusLabel }}</strong>
        <span v-if="article.moderationId && article.status === 3">作者也已撤回</span>
        <template v-if="article.moderationId">
            <span v-if="appealPending" role="status">{{ article.moderationReview ? '申诉处理中' : '申诉已提交' }}</span>
            <span v-else-if="revisionPending" role="status">修订稿等待审核</span>
            <div v-else class="review-actions">
                <UiButton v-if="!article.moderationReview && !submitted" size="small" type="primary" plain
                    @click="openAppeal">申诉原下架决定</UiButton>
                <RouterLink class="activity-action"
                    :to="{ name: 'EditModerationRevision', params: { id: article.id, moderationId: article.moderationId } }">
                    修订后送审
                </RouterLink>
            </div>
        </template>
        <details v-if="article.moderationId" class="management-details">
            <summary>处置详情</summary>
            <dl>
                <dt>下架时间</dt>
                <dd><time v-if="article.moderatedAt" :datetime="article.moderatedAt.replace(' ', 'T')">{{ article.moderatedAt }}</time><span v-else>未记录</span></dd>
                <dt>下架原因</dt>
                <dd>{{ article.moderationReason || '未记录' }}</dd>
                <template v-if="article.moderationReview">
                    <dt>申请说明</dt>
                    <dd>{{ article.moderationReview.request }}</dd>
                    <dt>原处置申诉</dt>
                    <dd>{{ article.moderationReview.reviewedAt ? '复审已完成，维持下架' : '等待管理员复审' }}</dd>
                    <template v-if="article.moderationReview.reviewedAt">
                        <dt>复审说明</dt>
                        <dd>{{ article.moderationReview.reason }}</dd>
                    </template>
                </template>
            </dl>
            <dl v-if="article.moderationRevision">
                <dt>修订稿</dt><dd>{{ revisionPending ? '等待修订审核' : '修订稿未通过' }}</dd>
                <dt>修改说明</dt><dd>{{ article.moderationRevision.submissionReason }}</dd>
                <template v-if="article.moderationRevision.reason">
                    <dt>审核说明</dt><dd>{{ article.moderationRevision.reason }}</dd>
                </template>
            </dl>
        </details>
        <UiOverlay v-if="article.moderationId" v-model="requesting" title="申诉原下架决定"
            width="32rem" destroy-on-close :dismissible="!submitting" :aria-busy="submitting">
            <form :id="formId" class="appeal-form" @submit.prevent="submitReview">
                <div v-if="article.moderationReason" class="appeal-reason">
                    <strong>下架原因</strong>
                    <p>{{ article.moderationReason }}</p>
                </div>
                <div class="appeal-label">
                    <label :for="`${formId}-reason`">申诉说明</label>
                    <span>{{ reason.length }} / 500</span>
                </div>
                <UiInput :id="`${formId}-reason`" v-model="reason" type="textarea" :rows="5"
                    maxlength="500" required autofocus :disabled="submitting" :aria-describedby="`${formId}-hint`"
                    placeholder="说明你对原下架决定有异议的原因" />
                <p :id="`${formId}-hint`" class="appeal-hint">可附上原始来源或说明所在段落，方便管理员复核。</p>
                <p v-if="error" class="appeal-error" role="alert">{{ error }}</p>
            </form>
            <template #footer>
                <div class="appeal-actions">
                    <UiButton :disabled="submitting" @click="requesting = false">取消</UiButton>
                    <UiButton :form="formId" native-type="submit" type="primary" :disabled="!reason.trim()"
                        :loading="submitting">{{ submitting ? '正在提交…' : '提交申诉' }}</UiButton>
                </div>
            </template>
        </UiOverlay>
    </div>
</template>

<script setup>
import { computed, ref, useId } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { requestArticleModerationReview } from '@/views/article/_domain/article.js';

const props = defineProps({ article: { type: Object, required: true } });
const emit = defineEmits(['review-requested']);
const statusLabel = computed(() => ({ 1: '待审核', 2: '已发布', 3: '作者已撤回' })[props.article.status]);
const requesting = ref(false);
const submitting = ref(false);
const submitted = ref(false);
const revisionPending = computed(() => !!props.article.moderationRevision && !props.article.moderationRevision.reviewedAt);
const appealPending = computed(() => props.article.moderationReview ? !props.article.moderationReview.reviewedAt : submitted.value);
const reason = ref('');
const error = ref('');
const formId = useId();
function openAppeal() {
    error.value = '';
    requesting.value = true;
}

async function submitReview() {
    if (submitting.value || !reason.value.trim()) return;
    submitting.value = true;
    error.value = '';
    try {
        await requestArticleModerationReview(props.article.id, props.article.moderationId, reason.value.trim());
        submitted.value = true;
        requesting.value = false;
        emit('review-requested');
    } catch (err) {
        error.value = err?.message || '复审申请提交失败，请重试';
    } finally {
        submitting.value = false;
    }
}

</script>

<style scoped>
.management-status { min-width: 0; overflow-wrap: anywhere; }
.management-status strong, .management-status span { display: inline-block; margin-right: 8px; }
.management-details { margin-top: 4px; }
.management-details summary { cursor: pointer; color: var(--color-primary); }
.management-details dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 6px 12px; margin: 8px 0; }
.management-details dd { margin: 0; white-space: pre-wrap; }
.review-actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
.appeal-form { display: grid; gap: var(--space-2); }
.appeal-reason, .appeal-error { padding: var(--space-3); border-radius: var(--border-radius-base); white-space: pre-wrap; overflow-wrap: anywhere; }
.appeal-reason { background: var(--bg-color-base); margin-bottom: var(--space-2); }
.appeal-reason strong { display: block; margin: 0 0 var(--space-1); }
.appeal-label, .appeal-actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--space-2); }
.appeal-label { justify-content: space-between; font-weight: 650; }
.appeal-label span, .appeal-hint { color: var(--text-color-secondary); font-size: var(--font-size-small); }
.appeal-actions { justify-content: flex-end; }
.appeal-error { background: color-mix(in srgb, var(--color-danger) 13%, var(--bg-color-white)); }
</style>
