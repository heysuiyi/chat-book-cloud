<template>
    <div class="workspace-page">
        <h1 class="activity-title">我的草稿</h1>
        <p v-if="loading" class="activity-state" role="status">正在加载草稿…</p>
        <div v-else-if="failed" class="activity-state" role="alert">
            <p>草稿加载失败</p>
            <button class="activity-action" type="button" @click="fetchDrafts">重试</button>
        </div>
        <ul v-else-if="drafts.length" class="activity-list" aria-label="草稿列表">
            <li v-for="draft in drafts" :key="draft.id" class="activity-card activity-card--managed">
                <span class="activity-icon" aria-hidden="true"><el-icon><DocumentCopy /></el-icon></span>
                <div>
                    <h2 class="activity-card-title">{{ draft.title || '无标题' }}</h2>
                    <p v-if="draft.abstractText" class="activity-meta">{{ draft.abstractText }}</p>
                    <p v-if="draft.updateTime" class="activity-meta">最后保存于 {{ formatDate(draft.updateTime) }}</p>
                </div>
                <div class="activity-card-actions">
                    <el-button link type="primary" @click="handleEdit(draft)">编辑</el-button>
                    <el-button link type="danger" @click="handleDelete(draft)">删除</el-button>
                </div>
            </li>
        </ul>
        <p v-else class="activity-state" role="status">暂无草稿</p>

        <div v-if="totalDrafts > pageSize" class="activity-page-control">
            <el-pagination layout="prev, pager, next" :total="totalDrafts" :page-size="pageSize"
                :current-page="currentPage" :disabled="loading" @update:current-page="handlePageChange" />
        </div>
    </div>
</template>

<script setup>
import { DocumentCopy } from '@element-plus/icons-vue';
import { useDraftLogic, useDraftFormatter } from './_hooks/useDraftLogic.js';

const {
    drafts, totalDrafts, pageSize, currentPage, loading, failed, fetchDrafts,
    handlePageChange, handleEdit, handleDelete
} = useDraftLogic();
const { formatDate } = useDraftFormatter();
</script>
