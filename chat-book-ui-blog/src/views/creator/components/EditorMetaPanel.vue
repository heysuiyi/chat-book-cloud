<template>
    <div class="right-sidebar c-editor-panel">
        <div class="right-sidebar-header c-editor-panel__header">
            <span class="right-sidebar-title c-editor-panel__title">属性设置</span>
            <UiIcon class="close-icon c-editor-panel__close" @click="$emit('close')">
                <Close />
            </UiIcon>
        </div>
        <div class="right-sidebar-body c-editor-panel__body">
            <div class="ui-form">
                <div class="ui-form-item"><span class="ui-form-item__label">内容类型</span>
                    <UiSelect v-model="contentType" aria-label="内容类型" placeholder="请选择内容类型"
                        :options="[{ label: '学习/教程', value: 0 }, { label: '实战/项目', value: 1 }]" />
                </div>
                <div class="ui-form-item"><span class="ui-form-item__label">文章标签</span>
                    <div class="tag-selection">
                        <div class="tag-group">
                            <span class="tag-group-label">技术栈（可选1-3个）</span>
                            <div class="ui-check-group" role="group" aria-label="技术栈">
                                <label v-for="tag in techTags" :key="tag.id" class="ui-check">
                                    <input type="checkbox" :checked="selectedTechTags.includes(tag.id)" @change="toggleTechTag(tag.id, $event.target.checked)" />
                                    <UiTag :color="tag.color" size="small" effect="dark">{{ tag.name }}</UiTag>
                                </label>
                            </div>
                        </div>
                        <div class="tag-group">
                            <span class="tag-group-label">学习路径（可选1个）</span>
                            <div class="ui-check-group" role="group" aria-label="学习路径">
                                <label v-for="tag in pathTags" :key="tag.id" class="ui-check">
                                    <input type="radio" :name="pathGroup" :checked="selectedPathTag === tag.id" @change="$emit('change-path-tag', tag.id)" />
                                    <UiTag :color="tag.color" size="small" effect="dark">{{ tag.name }}</UiTag>
                                </label>
                            </div>
                        </div>
                    </div>
                </div>
            </div>
        </div>
    </div>
</template>

<script setup>
import UiSelect from '@/components/ui/UiSelect.vue';
import { UiIcon, UiTag } from '@/components/ui/primitives.js';
import { computed, useId } from 'vue';
import { X as Close } from '@/components/ui/icons.js';

const props = defineProps({
    publishForm: {
        type: Object,
        required: true,
    },
    techTags: {
        type: Array,
        default: () => [],
    },
    pathTags: {
        type: Array,
        default: () => [],
    },
    selectedTechTags: {
        type: Array,
        default: () => [],
    },
    selectedPathTag: {
        type: [Number, String],
        default: null,
    },
});

const emit = defineEmits(['change-tech-tags', 'change-path-tag', 'close']);

const contentType = computed({
    get: () => props.publishForm.contentType,
    set: (value) => {
        props.publishForm.contentType = value;
    }
});

const pathGroup = useId();

function toggleTechTag(id, checked) {
    const value = checked ? [...props.selectedTechTags, id] : props.selectedTechTags.filter(tag => tag !== id);
    emit('change-tech-tags', value);
}
</script>
