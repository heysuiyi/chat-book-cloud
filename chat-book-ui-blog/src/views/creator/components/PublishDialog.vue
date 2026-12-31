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
                <div class="form-label">
                    作者标签
                    <span class="tag-count" role="status" :aria-label="`已选 ${tagCount} 个标签，需选 1 到 5 个`">{{ tagCount }}/5</span>
                </div>
                <UiSelect :model-value="publishForm.authorTags" :options="tagChoices"
                    aria-label="作者标签" multiple searchable allow-create :multiple-limit="5"
                    :placeholder="tagCount ? '' : '至少 1 个，回车添加'"
                    @update:model-value="handleAuthorTagsChange" @search="handleTagKeywordInput"
                    @visible-change="handleTagDropdownVisible" />
            </div>

            <div class="form-item">
                <div class="form-label">文章类型</div>
                <div class="publish-options" role="radiogroup" aria-label="文章类型">
                    <label v-for="option in articleTypeOptions" :key="option.value">
                        <input v-model="publishForm.articleType" type="radio" name="article-type" :value="option.value" />
                        {{ option.label }}
                    </label>
                </div>
            </div>

            <div class="form-item">
                <div class="form-label">创作声明</div>
                <div class="publish-options" role="group" aria-label="创作声明">
                    <label v-for="option in creationStatementOptions" :key="option.value">
                        <input v-model="publishForm.creationStatements" type="checkbox" :value="option.value" />
                        {{ option.label }}
                    </label>
                </div>
            </div>

            <div class="form-item">
                <div class="form-label">栏目分类</div>
                <UiSelect v-model="publishForm.category" :options="normalizedCategoryOptions"
                    aria-label="栏目分类" placeholder="未选择" clearable />
            </div>

            <div class="form-item">
                <div class="form-label">内容类型</div>
                <div class="publish-options" role="radiogroup" aria-label="内容类型">
                    <label><input v-model="publishForm.contentType" type="radio" name="content-type" :value="0" />学习/教程</label>
                    <label><input v-model="publishForm.contentType" type="radio" name="content-type" :value="1" />实战/项目</label>
                </div>
            </div>

            <div class="form-item">
                <div class="form-label">
                    文章摘要
                    <UiButton text class="extract-summary" size="small" aria-label="AI 提取摘要"
                        :loading="summaryGenerating" @click="$emit('extract-summary')">
                        <Sparkles v-if="!summaryGenerating" :size="14" aria-hidden="true" />
                        {{ summaryGenerating ? '提取中' : 'AI 提取' }}
                    </UiButton>
                </div>
                <UiInput v-model="publishForm.abstractText" type="textarea" aria-label="文章摘要" maxlength="255"
                    :rows="4" placeholder="简要介绍文章内容" resize="vertical" />
            </div>
        </div>

        <template #footer>
            <div class="drawer-footer ui-confirm-actions">
                <UiButton text @click="visible = false">返回画布</UiButton>
                <UiButton type="primary" :disabled="summaryGenerating || saving || !tagCount || !publishForm.articleType"
                    @click="$emit('confirm')">提交审核</UiButton>
            </div>
        </template>
    </UiOverlay>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiSelect from '@/components/ui/UiSelect.vue';
import { computed } from 'vue';
import { Sparkles } from '@/components/ui/icons.js';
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

const tagCount = computed(() => props.publishForm.authorTags?.length ?? 0);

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
