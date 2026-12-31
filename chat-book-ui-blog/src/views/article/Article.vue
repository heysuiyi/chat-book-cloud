<template>
    <div ref="pageRef" class="article-page" :class="{ 'article-page--compact': isCompact }">
        <UiRequestState v-if="loadFailed" state="error" message="文章加载失败，请重试" @retry="queryArticleRequest" />
        <div v-else class="article-detail" :class="{ 'panel-open': isDocked }">
            <div class="article-paper">
                <ArticleHeader :article="article" />

                <ArticleActions :praise-stat="praiseStat" :collect-stat="collectStat"
                    :active-panel="activePanel" :show-right-panel="showRightPanel"
                    :is-self-author="isSelfAuthor" :author-action-loading="authorActionLoading"
                    :is-following="isFollowing" :follow-label="followLabel"
                    :reading-progress="readingProgress" @handleLike="handleLike"
                    @handleFavorite="handleFavorite" @handleComment="handleComment"
                    @handleFollow="handleFollow"
                    @openDefaultPanel="openDefaultPanel" />

                <div ref="contentRef" class="article-content">
                    <RichTextViewer :html="articleHtml" variant="article" :theme="articleTheme" as="article" />
                </div>

                <footer v-if="article.title" class="article-end">
                    <ArticleTagCard v-if="article.authorTags?.length" :article-id="articleId"
                        :author-tags="article.authorTags" />
                    <RelatedCard :key="articleId" :article-id="articleId" />
                </footer>
            </div>

            <aside v-if="isDocked" class="article-right" :aria-label="activePanelTitle"
                :style="{ width: rightSidebarWidth + 'px' }">
                <div class="resize-handle" @mousedown="startResize"></div>
                <component :is="activePanelComponent" :key="activePanelKey" v-bind="activePanelProps" />
            </aside>
        </div>

        <UiOverlay v-if="isCompact && !loadFailed" v-model="showRightPanel" :title="activePanelTitle" direction="btt" size="70dvh"
            class="mobile-panel-drawer" :lock-scroll="activePanel !== PANEL_TYPE.DEFAULT"
            :body-class="activePanel === PANEL_TYPE.COMMENT ? 'mobile-discussion-drawer-body' : undefined"
            destroy-on-close>
            <component :is="activePanelComponent" :key="activePanelKey" v-bind="activePanelProps"
                @select="showRightPanel = false" />
        </UiOverlay>
    </div>
</template>

<script setup>
import UiRequestState from '@/components/ui/UiRequestState.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from "vue-router";
import RichTextViewer from "@/components/common/rich-text/RichTextViewer.vue";
import { buildRichTextHtml } from "@/components/common/rich-text/content-pipeline.js";
import ArticleViewerToc from '@/views/article/components/ArticleViewerToc.vue';
import SidebarComment from '@/views/article/article-sidebar/SidebarComment.vue';
import ArticleTagCard from "@/views/article/components/ArticleTagCard.vue";
import RelatedCard from "@/views/article/components/RelatedCard.vue";
import ArticleActions from "@/views/article/components/ArticleActions.vue";
import ArticleHeader from "@/views/article/components/ArticleHeader.vue";
import { useArticleLogic } from "./_hooks/useArticleLogic.js";
import { useQualifiedRecommendationRead } from "./_hooks/useQualifiedRecommendationRead.js";
import { PANEL_TYPE } from "./_utils/config.js";
import { useSiteTheme } from '@/composables/useSiteTheme.js';

const route = useRoute();
const router = useRouter();
const articleId = computed(() => route.params.id);
const pageRef = ref(null);
const contentRef = ref(null);

const componentMap = {
    [PANEL_TYPE.DEFAULT]: ArticleViewerToc,
    [PANEL_TYPE.COMMENT]: SidebarComment
};

const {
    article,
    praiseStat,
    collectStat,
    activePanel,
    showRightPanel,
    authorRelation,
    isSelfAuthor,
    authorActionLoading,
    rightSidebarWidth,
    startResize,
    queryArticleRequest,
    loadFailed,
    handleLike,
    handleComment,
    handleFavorite,
    handleFollow,
    openDefaultPanel
} = useArticleLogic(articleId);

const articleHtml = computed(() => buildRichTextHtml(article.value?.content || '',
    article.value?.contentFormat === 'MARKDOWN' ? 'markdown' : 'html'));
const { articleTheme } = useSiteTheme();

const isFollowing = computed(() => authorRelation.value >= 0);
const followLabel = computed(() => {
    if (authorRelation.value === 1) {
        return '互关';
    }
    if (authorRelation.value === 0) {
        return '已关注';
    }
    if (authorRelation.value === -2) {
        return '回关';
    }
    return '关注';
});

const activePanelProps = computed(() => {
    if (activePanel.value === PANEL_TYPE.DEFAULT) {
        return {
            showTitle: !isCompact.value,
            articleHtml: articleHtml.value,
            contentTarget: contentRef.value
        };
    }

    return { articleId: articleId.value, showTitle: !isCompact.value, locateCitation };
});

function locateCitation({ paragraph, quote }) {
    const selector = 'p,h1,h2,h3,h4,h5,h6,li,dt,dd,pre,th,td,figcaption';
    const hidden = 'script,style,template,noscript,[hidden],[aria-hidden="true"]';
    const content = contentRef.value?.firstElementChild;
    if (!content) return false;
    const blocks = Array.from(content.querySelectorAll(selector))
        .filter(block => !block.closest(hidden) && !block.querySelector(selector) && block.textContent.trim());
    const normalize = text => text.replace(/\s+/g, ' ').trim();
    const containsQuote = block => normalize(block.innerText || block.textContent).includes(normalize(quote));
    const numbered = blocks[paragraph - 1];
    const matches = (blocks.length ? blocks : [content]).filter(containsQuote);
    const target = numbered && containsQuote(numbered) ? numbered : matches.length === 1 ? matches[0] : null;
    if (!target) return false;
    if (isCompact.value) showRightPanel.value = false;
    void nextTick(() => {
        target.setAttribute('tabindex', '-1');
        target.addEventListener('blur', () => target.removeAttribute('tabindex'), { once: true });
        target.focus({ preventScroll: true });
        target.scrollIntoView({ block: 'center' });
    });
    return true;
}

const activePanelComponent = computed(() => componentMap[activePanel.value] || ArticleViewerToc);
const activePanelKey = computed(() => `${activePanel.value}-${articleId.value}`);

const activePanelTitle = computed(() => {
    switch (activePanel.value) {
        case PANEL_TYPE.DEFAULT: return '目录';
        case PANEL_TYPE.COMMENT: return '评论';
        default: return '阅读工具';
    }
});

watch(articleId, queryArticleRequest, { immediate: true });

const COMPACT_WIDTH = 820;
const isCompact = ref(window.innerWidth < COMPACT_WIDTH);
const isDocked = computed(() => !isCompact.value && showRightPanel.value);
const readingProgress = ref(0);
const readableContent = computed(() => (
    String(article.value?.id) === articleId.value && articleHtml.value ? contentRef.value : null
));
useQualifiedRecommendationRead({
    articleId,
    content: readableContent,
    readingProgress,
    getRecommendation: (id) => {
        const { articleRecommendation, homeRecommendationId } = router.options.history.state;
        if (articleRecommendation) {
            return articleRecommendation.articleId === id ? articleRecommendation : null;
        }
        return homeRecommendationId ? { batchId: homeRecommendationId, surface: 'home' } : null;
    }
});
let layoutObserver;

const updateReadingProgress = () => {
    if (!contentRef.value || !articleHtml.value) {
        readingProgress.value = 0;
        return;
    }

    const bounds = contentRef.value.getBoundingClientRect();
    const style = getComputedStyle(contentRef.value);
    const topInset = parseFloat(style.scrollMarginTop) || 0;
    const bottomInset = parseFloat(style.scrollMarginBottom) || 0;
    const bottomEdge = window.innerHeight - bottomInset;
    const distance = Math.max(0, bounds.height - (bottomEdge - topInset));
    readingProgress.value = distance > 0
        ? Math.round(Math.min(1, Math.max(0, (topInset - bounds.top) / distance)) * 100)
        : (bounds.bottom <= bottomEdge ? 100 : 0);
};

const updateLayout = () => {
    const width = pageRef.value?.clientWidth || window.innerWidth;
    isCompact.value = width < COMPACT_WIDTH;
    updateReadingProgress();
};

watch(isCompact, (compact) => {
    if (activePanel.value === PANEL_TYPE.DEFAULT) {
        showRightPanel.value = !compact;
    }
}, { immediate: true });

watch(articleHtml, updateReadingProgress, { flush: 'post' });

onMounted(() => {
    updateLayout();
    if (typeof ResizeObserver !== 'undefined') {
        layoutObserver = new ResizeObserver(updateLayout);
        layoutObserver.observe(pageRef.value);
        layoutObserver.observe(contentRef.value);
    }
    window.addEventListener('resize', updateLayout);
    window.addEventListener('scroll', updateReadingProgress, { passive: true });
});

onUnmounted(() => {
    layoutObserver?.disconnect();
    window.removeEventListener('resize', updateLayout);
    window.removeEventListener('scroll', updateReadingProgress);
});
</script>
