<template>
    <div class="workspace-page">
        <h1 class="activity-title">我的草稿</h1>
        <p v-if="loading" class="activity-state" role="status">正在加载草稿…</p>
        <div v-else-if="failed" class="activity-state" role="alert">
            <p>草稿加载失败</p>
            <button class="activity-action" type="button" @click="fetchDrafts">重试</button>
        </div>
        <ul v-else-if="drafts.length" class="activity-list" aria-label="草稿列表">
            <ArticleListCard v-for="draft in drafts" :key="draft.id" :post="draft" detailed
                :to="{ name: 'Edit', params: { id: draft.id } }"
                :timestamp="draft.updateTime ?? ''" date-label="最后保存于 ">
                <template #actions>
                    <UiButton link type="primary" @click="handleEdit(draft)">编辑</UiButton>
                    <UiButton link type="danger" @click="handleDelete(draft)">删除</UiButton>
                </template>
            </ArticleListCard>
        </ul>
        <p v-else class="activity-state" role="status">暂无草稿</p>

        <div v-if="totalDrafts > pageSize" class="activity-page-control">
            <UiPagination label="草稿分页" :total="totalDrafts" :page-size="pageSize"
                :current-page="currentPage" :disabled="loading" @update:current-page="handlePageChange" />
        </div>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { useDraftLogic } from './_hooks/useDraftLogic.js';

const {
    drafts, totalDrafts, pageSize, currentPage, loading, failed, fetchDrafts,
    handlePageChange, handleEdit, handleDelete
} = useDraftLogic();
</script>
