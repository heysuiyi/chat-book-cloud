<template>
    <section v-if="!checking && !dismissed" v-show="!store.generatingDraft" ref="panel" tabindex="-1"
        class="tool-approval" aria-labelledby="tool-approval-title">
        <header class="approval-header">
            <h2 id="tool-approval-title">{{ confirmDeletion ? '再次确认删除草稿' : proposal.title }}</h2>
            <span v-if="isDraftGeneration && proposal.planVersion" class="plan-version">写作计划 v{{ proposal.planVersion }}</span>
        </header>
        <div class="approval-body">
            <p v-if="proposal.article || proposal.draftVersion" class="approval-target">
                <strong>{{ proposal.article?.title || '未命名文章' }}</strong>
                <span v-if="proposal.article?.articleId">#{{ proposal.article.articleId }}</span>
                <span v-if="proposal.draftVersion">v{{ proposal.draftVersion }}</span>
            </p>
            <div v-if="blockedReason" class="approval-warning" role="alert">
                {{ blockedReason }}
                <UiButton v-if="newerPublication" text size="small" :disabled="busy || store.chatting"
                    @click="requestLatest">重新核对 v{{ newerPublication }}</UiButton>
                <UiButton v-else text size="small" :disabled="busy" @click="refresh">刷新状态</UiButton>
            </div>
            <p v-if="confirmDeletion">删除后，这篇文章将从草稿箱移除。</p>
            <p v-if="publishing && !blockedReason">请先核对已保存版本的发布信息。</p>
            <p v-if="proposal.candidateVersionNo">拟采用 v{{ proposal.candidateVersionNo }}</p>
            <p v-if="!isDraftGeneration && proposal.planVersion && !proposal.draftVersion">写作计划 v{{ proposal.planVersion }}</p>
            <p v-if="proposal.instruction">{{ proposal.instruction }}</p>
            <details v-if="proposal.markdown && ['save_writing_plan', 'update_writing_plan'].includes(proposal.tool)">
                <summary>{{ proposal.tool === 'update_writing_plan' ? '查看修改后的计划' : '查看拟保存的计划' }}</summary>
                <pre class="plan-preview">{{ proposal.markdown }}</pre>
            </details>
            <p v-if="proposal.editMode">{{ proposal.editMode === 'POLISH' ? '润色' : '改写并校验' }}</p>
            <p v-if="requiresFiles">使用所选资料生成并保存候选版本。</p>
            <p v-if="proposal.projectFileNames?.length">本次改稿资料 · {{ proposal.projectFileNames.join('、') }}</p>
            <dl v-if="change" class="edit-comparison">
                <div><dt>原文</dt><dd>{{ change.originalText }}</dd></div>
                <div class="replacement"><dt>修改后</dt><dd>{{ change.replacement || '删除这段原文' }}</dd></div>
            </dl>
            <p v-if="proposal.review?.archiveForBook">审稿结果将归档到书稿。</p>
            <details v-if="proposal.review?.evidence?.length">
                <summary>查看本次审稿引用的资料</summary>
                <div v-for="source in proposal.review.evidence" :key="source.sourceId">
                    <h3>{{ source.locator }}</h3>
                    <p>{{ source.excerpt }}</p>
                </div>
            </details>
            <ul v-if="proposal.facts?.length">
                <li v-for="fact in proposal.facts" :key="fact.factId">{{ fact.description || fact.factId }}</li>
            </ul>
            <p v-if="proposal.plan?.goal">{{ proposal.plan.goal }}</p>
            <p v-if="proposal.plan?.audience">读者 · {{ proposal.plan.audience }}</p>
            <component :is="isDraftGeneration ? 'details' : 'div'"
                v-if="planDocument || proposal.plan?.outline?.length || additionalDetails.length" class="draft-plan">
                <summary v-if="isDraftGeneration">查看写作计划</summary>
                <RichTextViewer v-if="planDocument" :html="planHtml" variant="chat" />
                <template v-else>
                    <ol v-if="proposal.plan?.outline?.length">
                        <li v-for="(item, index) in proposal.plan.outline" :key="index">{{ item }}</li>
                    </ol>
                    <details v-if="additionalDetails.length">
                        <summary>查看其余写作计划</summary>
                        <div v-for="group in additionalDetails" :key="group.label">
                            <h3>{{ group.label }}</h3>
                            <ul><li v-for="(item, index) in group.items" :key="index">{{ item }}</li></ul>
                        </div>
                    </details>
                </template>
            </component>
            <label v-if="requiresFiles">
                本次允许读取的项目资料
                <input type="file" multiple accept=".md,.txt,.vue,.js,.ts,.json,.csv,.html,.css"
                    :disabled="busy || Boolean(blockedReason)" @change="files = Array.from($event.target.files)" />
            </label>
            <p v-if="busy" role="status">正在处理工具请求…</p>
            <p v-if="error" role="alert">{{ error }}</p>
        </div>
        <div class="approval-actions">
            <UiButton :disabled="busy" @click="decide(false)">继续讨论</UiButton>
            <UiButton v-if="publishing" type="primary" :disabled="busy || !canApprove" @click="reviewing = true">
                核对发布信息
            </UiButton>
            <UiButton v-else type="primary" :disabled="busy || !canApprove" @click="decide(true)">
                {{ confirmDeletion ? '确认删除' : proposal.tool === 'start_article_draft' ? '确认生成' : '允许本次操作' }}
            </UiButton>
        </div>
        <UiOverlay v-if="reviewing" v-model="reviewing" title="核对发布信息" direction="rtl" size="460px"
            class="publish-drawer publication-review" :dismissible="!busy">
            <p v-if="blockedReason" class="approval-warning" role="alert">{{ blockedReason }}</p>
            <template v-else-if="publication">
                <h3>{{ publication.title }} · v{{ proposal.draftVersion }}</h3>
                <dl class="publication-details">
                    <dt>作者标签</dt><dd>{{ publication.authorTags.join('、') || '尚未填写，请先补充作者标签' }}</dd>
                    <dt>文章类型</dt><dd>{{ ARTICLE_TYPE_NAMES[publication.articleType] || '未选择' }}</dd>
                    <dt>创作声明</dt>
                    <dd>{{ publication.creationStatements.map(key => CREATION_STATEMENT_NAMES[key]).join('、') || '无' }}</dd>
                    <dt>栏目分类</dt><dd>{{ CATEGORY_NAMES[publication.category] || '未选择' }}</dd>
                    <dt>内容类型</dt><dd>{{ ['学习/教程', '实战/项目'][publication.contentType] || '未分类' }}</dd>
                    <dt>文章摘要</dt><dd>{{ publication.abstractText || '未填写' }}</dd>
                    <template v-if="publication.cover">
                        <dt>文章封面</dt><dd><img :src="publication.cover" alt="文章封面预览" /></dd>
                    </template>
                </dl>
                <UiButton text type="primary" :disabled="busy" @click="editPublication">在画布中编辑发布信息</UiButton>
            </template>
            <p v-if="error" role="alert">{{ error }}</p>
            <template #footer>
                <p class="review-note">只提交本次核对的已保存版本，审核通过后公开。</p>
                <div class="drawer-footer ui-confirm-actions">
                    <UiButton :disabled="busy" @click="reviewing = false">取消</UiButton>
                    <UiButton type="primary" :loading="busy" :disabled="!canApprove || !publication?.authorTags.length"
                        @click="decide(true)">确认送审</UiButton>
                </div>
            </template>
        </UiOverlay>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { ARTICLE_TYPE_NAMES, CATEGORY_NAMES, CREATION_STATEMENT_NAMES } from '@/constants';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { getWritingPlanMarkdown, isAgentToolAvailable } from '@/views/creator/_domain/agent.js';

const props = defineProps({ proposal: { type: Object, required: true }, publication: Object });
const emit = defineEmits(['discuss', 'edit-publication']);
const change = computed(() => props.proposal.preciseEdit ?? (props.proposal.repair && {
    originalText: props.proposal.repair.target.claim, replacement: props.proposal.repair.replacement
}));
const store = useAgentStudioStore();
const busy = ref(false);
const panel = ref(null);
defineExpose({ busy, focus: () => panel.value?.focus() });
const checking = ref(true);
const dismissed = ref(false);
const checkError = ref('');
const error = ref('');
const confirmDeletion = ref(false);
const publishing = computed(() => props.proposal.tool === 'publish_article_draft');
const newerPublication = computed(() => {
    const context = store.workspaceContext;
    const current = props.publication;
    const canvas = store.workspace?.article;
    if (!publishing.value || checkError.value || !current || canvas?.dirty || canvas?.saving
        || !current.articleId || current.articleId !== props.proposal.article?.articleId
        || current.articleId !== store.targetArticleId || context?.articleId !== current.articleId
        || context.versionNo !== current.version || !(current.version > props.proposal.draftVersion)
        || !context.tools?.some(item => item.id === props.proposal.tool)) return null;
    return current.version;
});
const reviewing = ref(false);
const files = ref([]);
let unmounted = false;
const isDraftGeneration = computed(() => props.proposal.tool === 'start_article_draft');
const planDocument = computed(() => isDraftGeneration.value ? getWritingPlanMarkdown(props.proposal.plan) : '');
const planHtml = computed(() => buildRichTextHtml(planDocument.value, 'markdown'));
const requiresFiles = computed(() => props.proposal.tool === 'revise_with_project_files' && !props.proposal.projectFileNames?.length);
const blockedReason = computed(() => {
    if (checkError.value) return checkError.value;
    const { article, draftVersion, planVersion, tool } = props.proposal;
    const context = store.workspaceContext;
    const articleId = store.targetArticleId;
    const canvas = store.workspace?.article;
    const planTool = ['save_writing_plan', 'update_writing_plan', 'read_writing_plan'].includes(tool);
    if (article || draftVersion || (!planTool && !isDraftGeneration.value)) {
        if (!article?.articleId || !context || !draftVersion) return '无法核对本次操作的文章或版本。';
        if (article.articleId !== articleId || context.articleId !== articleId
            || (canvas && canvas.articleId !== articleId)) return '这项操作针对另一篇文章，请核对当前对话和画布。';
        if (context.versionNo !== draftVersion || (canvas?.versionNo && canvas.versionNo !== draftVersion)
            || (canvas?.saved?.versionNo && canvas.saved.versionNo !== draftVersion)) {
            return '文章版本已变化，请重新发起操作。';
        }
        if (canvas?.saving || canvas?.dirty) return '请先保存画布中的修改，再核对最新版本。';
        if (publishing.value) {
            const current = props.publication;
            if (!current || current.articleId !== articleId || current.version !== draftVersion) return '请在画布中核对当前稿件和版本。';
            if (!current.title.trim() || current.empty) return '请先在画布中补齐文章标题和正文。';
        }
    } else if (isDraftGeneration.value && articleId) {
        return '当前对话已选用文章，无法继续生成首稿。';
    }
    if (context && (context.articleId ?? null) !== (articleId ?? null)) return '当前对话的稿件已变化，请刷新状态。';
    if (context && !context.tools?.some(item => item.id === tool)) return '当前状态下无法使用此工具。';
    if (!draftVersion && context && planVersion != null && planVersion !== (context.plan?.version ?? 0)) {
        return '写作计划已变化，请重新发起操作。';
    }
    return '';
});
const canApprove = computed(() => !blockedReason.value && (!requiresFiles.value || files.value.length > 0));
const additionalDetails = computed(() => [
    { label: '素材', items: props.proposal.plan?.materials },
    { label: '写作要求', items: props.proposal.plan?.styleRules },
    { label: '待核实问题', items: props.proposal.plan?.openQuestions }
].filter(group => group.items?.length));

async function checkAvailability() {
    const { sessionId, approvalId } = props.proposal;
    try {
        const available = await isAgentToolAvailable({ sessionId, approvalId });
        if (!available && !unmounted && store.pendingApproval?.approvalId === approvalId) {
            await store.refreshPendingApproval(sessionId, approvalId);
        }
        dismissed.value = !available && store.pendingApproval?.approvalId !== approvalId;
        checkError.value = '';
    } catch (failure) {
        checkError.value = failure?.message || '无法查询本次授权状态';
    } finally {
        checking.value = false;
    }
}

async function refresh() {
    if (busy.value) return;
    busy.value = true;
    try {
        await store.refreshWorkspaceContext();
        if (!unmounted) await checkAvailability();
    } catch (failure) {
        checkError.value = failure?.message || '无法刷新稿件状态';
    } finally {
        busy.value = false;
    }
}

onMounted(checkAvailability);
onBeforeUnmount(() => { unmounted = true; });

function editPublication() {
    reviewing.value = false;
    emit('edit-publication');
}

async function requestLatest() {
    const version = newerPublication.value;
    const proposal = props.proposal;
    if (!version || busy.value || store.chatting) return;
    busy.value = true;
    error.value = '';
    try {
        // 旧确认不会迁移到新版。先撤销旧请求，再为同一对话发起独立的核对请求。
        if (!await store.decideWorkspaceTool(proposal, false) || store.sessionId !== proposal.sessionId
            || store.targetArticleId !== proposal.article.articleId) return;
        dismissed.value = true;
        await store.sendMessage(`请重新核对稿件 v${version} 的发布信息。`, null, proposal.tool);
    } catch (failure) {
        error.value = failure?.message || '无法重新核对发布信息，请重试';
    } finally {
        busy.value = false;
    }
}

async function decide(approved) {
    if (busy.value || checking.value || (approved && !canApprove.value)) return;
    if (approved && publishing.value && (!reviewing.value || !props.publication?.authorTags.length)) return;
    const proposal = props.proposal;
    busy.value = true;
    error.value = '';
    try {
        const sources = approved && requiresFiles.value ? await Promise.all(files.value.map(async file => ({
            path: file.webkitRelativePath || file.name,
            text: await file.text()
        }))) : undefined;
        if (unmounted || (approved && !canApprove.value)) return;
        const result = await store.decideWorkspaceTool(proposal, approved, sources, confirmDeletion.value);
        if (unmounted) return;
        if (result?.requiresSecondConfirmation) {
            confirmDeletion.value = true;
        } else if (result && (!approved || proposal.tool !== 'start_article_draft')) {
            dismissed.value = true;
            if (!approved) emit('discuss');
        }
    } catch (failure) {
        error.value = failure?.message || '无法处理本次工具授权，请重试';
    } finally {
        busy.value = false;
    }
}
</script>

<style scoped>
.publication-details { display: grid; gap: 4px; margin: 20px 0; }
.publication-details dt { font-size: 13px; color: var(--text-color-secondary); }
.publication-details dd { margin: 0 0 12px; white-space: pre-wrap; overflow-wrap: anywhere; }
.publication-details img { max-width: 100%; max-height: 160px; border-radius: 10px; }
.tool-approval {
    display: grid;
    gap: 8px;
    margin-bottom: 10px;
    max-height: min(42dvh, 440px);
    grid-template-rows: auto minmax(0, 1fr) auto;
    padding: 14px 15px;
    border: 1px solid var(--border-color-base);
    border-radius: 14px;
    background: var(--bg-color-white);
    color: var(--text-color-primary);
    font-size: 13px;
    line-height: 1.65;
}

.tool-approval :is(h2, h3, p, ol, ul) { margin-block: 0; }
.approval-header { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 12px; }
.approval-target { display: flex; gap: 4px 8px; flex-wrap: wrap; align-items: baseline; }
.approval-target strong { color: var(--text-color-regular); font-weight: 550; }
.approval-target span { font-size: 12px; color: var(--text-color-secondary); }
.edit-comparison { margin: 0; display: grid; gap: 8px; }
.edit-comparison div {
    --change-color: var(--color-danger);
    display: grid;
    grid-template-columns: max-content minmax(0, 1fr);
    gap: 8px;
    padding: 8px 10px;
    border-radius: var(--border-radius-base);
    background: color-mix(in srgb, var(--change-color) 9%, var(--bg-color-white));
}
.edit-comparison .replacement { --change-color: var(--color-success); }
.edit-comparison dt { font-size: 12px; font-weight: 600; color: color-mix(in srgb, var(--change-color) 55%, var(--text-color-primary)); }
.edit-comparison dd { margin: 0; white-space: pre-wrap; }
.approval-warning { color: var(--color-danger); font-size: 13px; }
.plan-version { margin-inline-start: auto; color: var(--text-color-secondary); font-size: 12px; }
.approval-body {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    min-height: 0;
    gap: 8px;
    overflow: auto;
    overflow-wrap: anywhere;
}
.approval-body :deep(:is(ol, ul)) { padding-inline-start: 2em; }
.approval-body summary { width: fit-content; color: var(--color-primary-active); cursor: pointer; }
.draft-plan[open] summary { margin-bottom: 8px; }
.tool-approval h2 { font-size: 1rem; }
.tool-approval h3 { font-size: 0.95rem; }
.plan-preview { margin: 6px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; font: inherit; }
.approval-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.approval-actions .ui-button { font-size: 13px; min-height: 32px; }
@container (max-width: 340px) {
    .tool-approval { padding: 10px; }
    .approval-actions .ui-button { padding-inline: 9px; }
}
</style>
