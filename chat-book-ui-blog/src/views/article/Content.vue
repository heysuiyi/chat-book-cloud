<template>
    <div class="profile-articles">
        <div class="profile-articles__tools">
            <div role="group" aria-label="文章状态">
                <button v-for="filter in filters" :key="filter.label" type="button"
                    :aria-pressed="status === filter.status" @click="status = filter.status">{{ filter.label }}</button>
            </div>
            <RouterLink :to="{ name: 'BookCheck' }" aria-label="书稿检查" title="书稿检查">
                <BookOpen aria-hidden="true" /><span>书稿检查</span>
            </RouterLink>
        </div>

        <DraftBox v-if="status === 0" embedded />
        <UiRequestState v-else-if="loading" state="loading" message="正在加载文章…" />
        <UiRequestState v-else-if="failed" state="error" message="文章加载失败" @retry="fetchArticles" />
        <template v-else>
            <ul v-if="articles.length" class="activity-list" aria-label="我的文章">
                <ArticleListCard v-for="article in articles" :key="article.id" :post="article" detailed title-link-only
                    :to="article.status === 2 && !article.moderationId ? undefined : ''">
                    <template #meta>
                        <ArticleManagementStatus :key="article.moderationId" :article="article" @review-requested="fetchArticles" />
                        <time v-if="article.createTime" :datetime="article.createTime.slice(0, 10)">{{ article.createTime.slice(0, 10) }}</time>
                        <span v-if="article.praiseCount != null">{{ article.praiseCount }} 赞</span>
                        <span v-if="article.collectCount != null">{{ article.collectCount }} 收藏</span>
                    </template>
                    <template #actions>
                        <UiDropdown placement="bottom-end" @command="manageArticle($event, article)">
                            <button class="profile-articles__more" type="button" :disabled="pending"
                                :aria-label="`管理文章：${article.title || '无标题'}`" title="管理文章">
                                <Ellipsis aria-hidden="true" />
                            </button>
                            <template #dropdown>
                                <div class="ui-dropdown-menu">
                                    <RouterLink v-if="!article.moderationId && article.status !== 1" class="ui-dropdown-item"
                                        :to="{ name: 'AgentStudio', query: { articleId: article.id } }">编辑</RouterLink>
                                    <UiDropdownItem v-if="article.status === 2" command="unpublish">撤回</UiDropdownItem>
                                    <UiDropdownItem v-if="article.status === 3 && !article.moderationId" command="republish">重新发布</UiDropdownItem>
                                    <UiDropdownItem command="delete" class="profile-articles__delete">删除</UiDropdownItem>
                                </div>
                            </template>
                        </UiDropdown>
                    </template>
                </ArticleListCard>
            </ul>
            <UiRequestState v-else message="暂无符合条件的文章" />
            <UiPagination v-if="totalArticles > pageSize" class="activity-page-control" label="我的文章分页"
                :total="totalArticles" :page-size="pageSize" :current-page="currentPage" @update:current-page="handlePageChange" />
        </template>
    </div>
</template>

<script setup>
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import UiPagination from '@/components/ui/UiPagination.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { BookOpen, Ellipsis } from '@/components/ui/icons.js';
import DraftBox from '@/views/creator/DraftBox.vue';
import { useCreativeLogic } from '@/views/creator/_hooks/useCreativeLogic.js';
import ArticleListCard from './components/ArticleListCard.vue';
import ArticleManagementStatus from './components/ArticleManagementStatus.vue';

const emit = defineEmits(['published-change']);
const filters = [
    { label: '全部' }, { label: '已发布', status: 2 }, { label: '待审核', status: 1 },
    { label: '已撤回', status: 3 }, { label: '草稿', status: 0 }
];
const {
    articles, loading, failed, pending, fetchArticles, totalArticles, pageSize, currentPage, status,
    handlePageChange, manageArticle
} = useCreativeLogic(() => emit('published-change'));
</script>

<style scoped>
.profile-articles__tools, .profile-articles__tools > div, .profile-articles__tools a {
    display: flex;
    align-items: center;
    gap: 4px;
    flex-wrap: wrap;
}

.profile-articles__tools { justify-content: space-between; margin: 14px 0 8px; font-size: 13px; }
.profile-articles__tools a, .profile-articles__tools button, .profile-articles__more {
    border: 0;
    padding: 7px 11px;
    border-radius: 20px;
    font: inherit;
    background: transparent;
    color: var(--text-color-secondary);
    text-decoration: none;
}
.profile-articles__tools a { margin-left: auto; }
.profile-articles__tools svg { width: 16px; height: 16px; }
.profile-articles__tools :is(a,button):hover, .profile-articles__more:hover { background: var(--activity-hover); }
.profile-articles__tools [aria-pressed="true"] { background: var(--profile-subtle); color: var(--text-color-primary); font-weight: 650; }
.profile-articles__more { display: grid; place-items: center; padding: 7px; }
.profile-articles__more svg { width: 20px; height: 20px; }
.profile-articles__delete { color: var(--color-danger); }
a.ui-dropdown-item { text-decoration: none; }
@media (max-width: 520px) {
    .profile-articles__tools button { padding-inline: clamp(5px, 1.8vw, 9px); }
    .profile-articles__tools a { padding-inline: 6px; }
}
@media (max-width: 380px) {
    .profile-articles__tools a span { display: none; }
}
</style>
