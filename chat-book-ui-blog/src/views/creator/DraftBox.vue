<template>
    <div :class="{ 'workspace-page': !embedded }">
        <h1 v-if="!embedded" class="activity-title">我的草稿</h1>
        <UiRequestState v-if="loading" state="loading" message="正在加载草稿…" />
        <UiRequestState v-else-if="failed" state="error" message="草稿加载失败" @retry="fetchDrafts" />
        <ul v-else-if="drafts.length" class="activity-list" aria-label="草稿列表">
            <ArticleListCard v-for="draft in drafts" :key="draft.id" :post="draft" detailed hide-view-count
                :to="{ name: 'AgentStudio', query: { articleId: draft.id } }"
                :timestamp="draft.updateTime ?? ''" date-label="最后保存于 ">
                <template #actions>
                    <UiButton link type="primary" @click="handleEdit(draft)">编辑</UiButton>
                    <UiButton link type="danger" @click="handleDelete(draft)">删除</UiButton>
                </template>
            </ArticleListCard>
        </ul>
        <UiRequestState v-else message="暂无草稿" />

        <div v-if="totalDrafts > pageSize" class="activity-page-control">
            <UiPagination label="草稿分页" :total="totalDrafts" :page-size="pageSize"
                :current-page="currentPage" :disabled="loading" @update:current-page="handlePageChange" />
        </div>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { useDraftLogic } from './_hooks/useDraftLogic.js';

defineProps({ embedded: Boolean });

const {
    drafts, totalDrafts, pageSize, currentPage, loading, failed, fetchDrafts,
    handlePageChange, handleEdit, handleDelete
} = useDraftLogic();
</script>
