<template>
    <UiOverlay
        v-model="visible"
        title="发布文章"
        direction="rtl"
        size="460px"
        class="publish-drawer"
        :close-on-click-modal="true">
        <div class="publish-form-content">
            <div class="form-item">
                <div class="form-label">作者标签 *</div>
                <UiSelect :model-value="publishForm.authorTags" :options="tagChoices" class="modern-select"
                    aria-label="作者标签" multiple searchable allow-create :multiple-limit="5"
                    placeholder="填写 1 到 5 个标签"
                    @update:model-value="handleAuthorTagsChange" @search="handleTagKeywordInput"
                    @visible-change="handleTagDropdownVisible" />
                <div class="field-caption">系统标签会根据后台映射自动生成。</div>
            </div>

            <div class="form-item">
                <div class="form-label">文章类型 *</div>
                <div class="segmented-control" role="group" aria-label="文章类型">
                    <button v-for="option in articleTypeOptions" :key="option.value" class="segment-item" type="button"
                        :aria-pressed="publishForm.articleType === option.value" @click="publishForm.articleType = option.value">
                        {{ option.label }}
                    </button>
                </div>
            </div>

            <div class="form-item">
                <div class="form-label">创作声明</div>
                <div class="modern-check-group ui-check-group" role="group" aria-label="创作声明">
                    <label v-for="option in creationStatementOptions" :key="option.value" class="ui-check">
                        <input v-model="publishForm.creationStatements" type="checkbox" :value="option.value" />
                        {{ option.label }}
                    </label>
                </div>
            </div>

            <div class="form-item">
                <div class="form-label">栏目分类 <span class="label-hint">选填</span></div>
                <UiSelect v-model="publishForm.category" :options="normalizedCategoryOptions"
                    aria-label="栏目分类" placeholder="可选分类" clearable class="modern-select" />
            </div>

            <div class="form-item">
                <div class="form-label">内容类型 <span v-if="contentType === 2" class="label-hint">未分类</span></div>
                <div class="segmented-control" role="group" aria-label="内容类型">
                    <button type="button" class="segment-item" :aria-pressed="contentType === 0" @click="contentType = 0">学习/教程</button>
                    <button type="button" class="segment-item" :aria-pressed="contentType === 1" @click="contentType = 1">实战/项目</button>
                </div>
            </div>

            <div class="form-item">
                <div class="form-label summary-label">
                    文章摘要
                    <UiButton text type="primary" size="small" :loading="summaryGenerating" @click="$emit('extract-summary')">
                        <Sparkles v-if="!summaryGenerating" :size="15" aria-hidden="true" />
                        {{ summaryGenerating ? '正在提取…' : 'AI 提取摘要' }}
                    </UiButton>
                </div>
                <UiInput v-model="publishForm.abstractText" type="textarea" aria-label="文章摘要" maxlength="255"
                    :rows="3" placeholder="一句话描述你的文章，或使用 AI 自动提取…"
                    class="modern-textarea" resize="none" />
            </div>

            <div class="form-item">
                <div class="form-label">文章封面</div>
                <UiUpload class="modern-uploader" :http-request="handleCoverUpload"
                    :before-upload="beforeCoverUpload">
                    <div v-if="publishForm.cover" class="cover-preview-wrapper">
                        <img :src="publishForm.cover" alt="文章封面预览" class="cover-preview" />
                        <div class="cover-preview-overlay">更换封面</div>
                    </div>
                    <div v-else class="cover-uploader-trigger">
                        <UiIcon class="upload-icon">
                            <UploadFilled />
                        </UiIcon>
                        <span class="upload-text">点击上传封面</span>
                    </div>
                </UiUpload>
            </div>
        </div>

        <template #footer>
            <p class="review-note">修改会随草稿自动保存。确认后提交审核，审核通过后公开。</p>
            <div class="drawer-footer">
                <UiButton @click="visible = false">返回画布</UiButton>
                <UiButton type="primary" :disabled="summaryGenerating || saving" @click="$emit('confirm')">确定发布</UiButton>
            </div>
        </template>
    </UiOverlay>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiSelect from '@/components/ui/UiSelect.vue';
import UiUpload from '@/components/ui/UiUpload.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { computed } from 'vue';
import { ImageUp as UploadFilled, Sparkles } from '@/components/ui/icons.js';
import { notify } from '@/utils/feedback.js';
import { ARTICLE_TYPE_NAMES, CREATION_STATEMENT_NAMES } from '@/constants';

const props = defineProps({
    modelValue: {
        type: Boolean,
        default: false,
    },
    publishForm: {
        type: Object,
        required: true,
    },
    categoryOptions: {
        type: Object,
        required: true,
    },
    authorTagOptions: {
        type: Array,
        default: () => [],
    },
    handleCoverUpload: {
        type: Function,
        required: true,
    },
    beforeCoverUpload: {
        type: Function,
        required: true,
    },
    saving: Boolean,
    summaryGenerating: {
        type: Boolean,
        default: false,
    },
});

const emit = defineEmits(['update:modelValue', 'confirm', 'change-author-tags', 'search-author-tags', 'extract-summary']);

const visible = computed({
    get: () => props.modelValue,
    set: (value) => {
        emit('update:modelValue', value);
    }
});

const tagChoices = computed(() => props.authorTagOptions.map(tag => ({ value: tag.name, label: tag.name })));

const normalizedCategoryOptions = computed(() => (
    Object.entries(props.categoryOptions).map(([value, label]) => ({
        value: Number(value),
        label,
    }))
));

const articleTypeOptions = computed(() => (
    Object.entries(ARTICLE_TYPE_NAMES).map(([value, label]) => ({
        value,
        label,
    }))
));

const creationStatementOptions = computed(() => (
    Object.entries(CREATION_STATEMENT_NAMES).map(([value, label]) => ({
        value,
        label,
    }))
));

const contentType = computed({
    get: () => props.publishForm.contentType || 0,
    set: (value) => {
        props.publishForm.contentType = value;
    }
});

const handleAuthorTagsChange = (values = []) => {
    const normalized = [...new Set((Array.isArray(values) ? values : [])
        .map((item) => String(item || '').trim().replace(/\s+/g, ' '))
        .filter(Boolean))];
    if (normalized.length > 5) {
        notify.warning('最多只能填写 5 个作者标签');
        emit('change-author-tags', normalized.slice(0, 5));
        return;
    }
    emit('change-author-tags', normalized);
};

const handleTagKeywordInput = (keyword) => {
    emit('search-author-tags', keyword);
};

const handleTagDropdownVisible = (visible) => {
    if (visible) {
        emit('search-author-tags', '');
    }
};
</script>
