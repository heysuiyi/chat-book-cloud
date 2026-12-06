<template>
    <div class="management-status">
        <strong>{{ article.moderationId ? '治理下架' : statusLabel }}</strong>
        <span v-if="article.moderationId && article.status === 3">作者也已撤回</span>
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
            <dl v-if="article.moderationRevision && !revisionSubmitted">
                <dt>修订稿</dt><dd>{{ revisionPending ? '等待修订审核' : '修订稿未通过' }}</dd>
                <dt>修改说明</dt><dd>{{ article.moderationRevision.submissionReason }}</dd>
                <template v-if="article.moderationRevision.reason">
                    <dt>审核说明</dt><dd>{{ article.moderationRevision.reason }}</dd>
                </template>
            </dl>
            <form v-if="!article.moderationReview && !submitted && requesting && !revisionPending" @submit.prevent="submitReview">
                <label>
                    <span>复审申请说明</span>
                    <UiInput v-model="reason" type="textarea" :rows="3" maxlength="500" required />
                </label>
                <div class="review-actions">
                    <UiButton native-type="submit" type="primary" :disabled="!reason.trim()" :loading="submitting">提交申请</UiButton>
                    <UiButton :disabled="submitting" @click="requesting = false">取消</UiButton>
                </div>
                <p v-if="error" role="alert">{{ error }}</p>
            </form>
            <p v-else-if="submitted && !article.moderationReview" role="status">复审申请已提交</p>
            <div v-if="!requesting && !editingRevision && !revisionPending && !revisionSubmitted && !appealPending" class="review-actions">
                <UiButton v-if="!article.moderationReview && !submitted" link @click="requesting = true">申诉原下架决定</UiButton>
                <UiButton link @click="editingRevision = true">修订后送审</UiButton>
            </div>
            <ArticleRevisionForm v-if="editingRevision && !revisionPending" :article-id="article.id"
                :moderation-id="article.moderationId" @close="editingRevision = false" @submitted="revisionSent" />
            <p v-if="revisionSubmitted && !revisionPending" role="status">修订稿已送审</p>
        </details>
    </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { requestArticleModerationReview } from '@/views/article/_domain/article.js';
import ArticleRevisionForm from './ArticleRevisionForm.vue';

const props = defineProps({ article: { type: Object, required: true } });
const emit = defineEmits(['review-requested']);
const statusLabel = computed(() => ({ 1: '待审核', 2: '已发布', 3: '作者已撤回' })[props.article.status]);
const requesting = ref(false);
const submitting = ref(false);
const submitted = ref(false);
const editingRevision = ref(false);
const revisionSubmitted = ref(false);
const revisionPending = computed(() => !!props.article.moderationRevision && !props.article.moderationRevision.reviewedAt);
const appealPending = computed(() => props.article.moderationReview ? !props.article.moderationReview.reviewedAt : submitted.value);
watch(() => props.article.moderationRevision?.id, () => { revisionSubmitted.value = false; });
const reason = ref('');
const error = ref('');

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

function revisionSent() {
    editingRevision.value = false;
    revisionSubmitted.value = true;
    emit('review-requested');
}
</script>

<style scoped>
.management-status { min-width: 0; overflow-wrap: anywhere; }
.management-status strong, .management-status span { display: inline-block; margin-right: 8px; }
.management-details { margin-top: 4px; }
.management-details summary { cursor: pointer; color: var(--color-primary); }
.management-details dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 6px 12px; margin: 8px 0; }
.management-details dd { margin: 0; white-space: pre-wrap; }
.management-details form { max-width: 36rem; }
.review-actions { display: flex; gap: 8px; margin-top: 8px; }
</style>
