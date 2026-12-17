<template>
    <div class="reader-feedback">
        <p ref="heading" class="reader-feedback__intro" tabindex="-1">撤销「不感兴趣」后，文章可以再次出现在首页推荐中。</p>
        <div class="reader-feedback__result" :class="{ 'has-result': undoSucceeded }">
            <p role="status">{{ undoSucceeded ? '已撤销「不感兴趣」。' : '' }}</p>
            <RouterLink v-if="undoSucceeded" :to="{ name: 'Home' }">查看首页推荐</RouterLink>
        </div>
        <UiRequestState v-if="loading" state="loading" message="正在加载推荐反馈…" />
        <UiRequestState v-else-if="loadFailed" state="error" message="推荐反馈加载失败" @retry="loadPage(page)" />
        <UiRequestState v-else-if="!records.length" message="暂无「不感兴趣」记录" />
        <ul v-else class="activity-list reader-feedback__list" aria-label="不感兴趣的文章">
            <li v-for="record in records" :key="record.articleId" class="reader-feedback__row">
                <div class="reader-feedback__details">
                    <h3>
                        <RouterLink v-if="record.available" :to="{ name: 'Article', params: { id: record.articleId } }">
                            {{ record.title }}
                        </RouterLink>
                        <span v-else>文章已不可用</span>
                    </h3>
                    <p>标记于 <time :datetime="record.markedAt">{{ record.markedAt.replace('T', ' ').slice(0, 16) }}</time></p>
                    <p v-if="failedArticleId === record.articleId" role="alert">撤销失败，请重试</p>
                </div>
                <UiButton class="reader-feedback__action" round :disabled="undoingArticleId !== null"
                    :loading="undoingArticleId === record.articleId"
                    :aria-label="`撤销不感兴趣：${record.available ? record.title : '文章已不可用'}`"
                    @click="undoFeedback(record.articleId, $event)">
                    撤销
                </UiButton>
            </li>
        </ul>
        <UiPagination class="activity-page-control" label="推荐反馈分页" :current-page="page" :page-size="pageSize"
            :total="total" :disabled="loading || undoingArticleId !== null" @update:current-page="loadPage" />
    </div>
</template>

<script setup>
import { nextTick, onMounted, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { getArticleNotInterestedPage, setArticleNotInterested } from '@/views/article/_domain/article.js';

const pageSize = 20;
const page = ref(1);
const total = ref(0);
const records = ref([]);
const loading = ref(true);
const loadFailed = ref(false);
const undoingArticleId = ref(null);
const failedArticleId = ref(null);
const undoSucceeded = ref(false);
const heading = ref(null);

async function loadPage(pageNo) {
    loading.value = true;
    loadFailed.value = false;
    failedArticleId.value = null;
    page.value = pageNo;

    try {
        let result = await getArticleNotInterestedPage(page.value, pageSize);
        let lastPage = Math.max(1, Math.ceil(result.total / pageSize));
        while (page.value > lastPage) {
            page.value = lastPage;
            result = await getArticleNotInterestedPage(page.value, pageSize);
            lastPage = Math.max(1, Math.ceil(result.total / pageSize));
        }
        if (!Array.isArray(result.list)) throw new Error('推荐反馈列表响应格式无效');
        records.value = result.list;
        total.value = result.total;
    } catch {
        loadFailed.value = true;
    } finally {
        loading.value = false;
    }
}

async function undoFeedback(articleId, event) {
    if (loading.value || undoingArticleId.value !== null) return;
    const trigger = event.currentTarget;
    const restoreFocus = document.activeElement === trigger;
    undoingArticleId.value = articleId;
    failedArticleId.value = null;
    undoSucceeded.value = false;
    try {
        await setArticleNotInterested(articleId, false);
        undoSucceeded.value = true;
        await loadPage(page.value);
    } catch {
        failedArticleId.value = articleId;
    } finally {
        undoingArticleId.value = null;
    }
    if (restoreFocus && undoSucceeded.value) {
        await nextTick();
        if (document.activeElement === document.body) heading.value?.focus({ preventScroll: true });
    }
}

onMounted(() => loadPage(page.value));
</script>

<style scoped>
.reader-feedback__intro {
    margin-bottom: 8px;
    color: var(--text-color-secondary);
    font-size: 13px;
}

.reader-feedback__result {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    gap: 6px 12px;
    font-size: 13px;
}

.reader-feedback__result.has-result {
    margin-bottom: 12px;
}

.reader-feedback__result p {
    margin: 0;
}

.reader-feedback__list {
    gap: 0;
}

.reader-feedback__row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 16px;
    padding: 14px 0;
}

.reader-feedback__row + .reader-feedback__row {
    border-top: 1px solid var(--border-color-light);
}

.reader-feedback__details {
    min-width: 0;
    overflow-wrap: anywhere;
}

.reader-feedback__details h3 {
    margin: 0;
    font-size: 15px;
}

.reader-feedback__details p {
    margin: 4px 0 0;
    font-size: 13px;
    color: var(--text-color-secondary);
}

.reader-feedback__details a {
    color: inherit;
    text-decoration: none;
}

.reader-feedback__result a,
.reader-feedback__details a:hover {
    color: var(--color-primary-active);
}

.reader-feedback__action {
    flex: none;
}
</style>
