import { computed, onScopeDispose, ref, unref } from 'vue';
import { notify } from '@/utils/feedback.js';
import { queryArticle } from "@/views/article/_domain/article.js";
import { recordArticleBrowse, updateCollection, updatePraise } from "@/views/article/_domain/interaction.js";
import { checkLogin } from "@/utils/http.js";
import { getUserBySelf, followUser, unfollowUser, getFriendRelation } from "@/views/user/_domain/user.js";
import { PANEL_TYPE, SIDEBAR_CONFIG } from "../_utils/config.js";

export function useArticleLogic(articleIdRef) {
  const article = ref({});
  const praiseStat = ref(0);
  const collectStat = ref(0);
  const activePanel = ref(PANEL_TYPE.DEFAULT);
  /** 默认保持右侧阅读辅助面板可见 */
  const showRightPanel = ref(true);
  let articleRequestId = 0;
  const loadFailed = ref(false);
  const pending = new Set();
  const currentUser = ref(null);
  const authorRelation = ref(-1);
  const isSelfAuthor = ref(false);
  const authorActionLoading = ref(false);

  const resizedSidebarWidth = ref(null);
  const rightSidebarWidth = computed(() => resizedSidebarWidth.value ?? (
    activePanel.value === PANEL_TYPE.COMMENT ? SIDEBAR_CONFIG.COMMENT_WIDTH : SIDEBAR_CONFIG.DEFAULT_WIDTH
  ));
  const isResizing = ref(false);

  const loadAuthorContext = async (authorId, requestId) => {
    if (requestId !== articleRequestId) return;
    authorRelation.value = -1;
    isSelfAuthor.value = false;

    if (!authorId || !localStorage.getItem('token')) {
      currentUser.value = null;
      return;
    }

    authorActionLoading.value = true;
    try {
      const self = await getUserBySelf();
      if (requestId !== articleRequestId) return;
      currentUser.value = self || null;

      const currentUserId = Number(self?.userId ?? self?.id);
      const normalizedAuthorId = Number(authorId);

      if (!currentUserId || !normalizedAuthorId) {
        return;
      }

      if (currentUserId === normalizedAuthorId) {
        isSelfAuthor.value = true;
        return;
      }

      const relation = await getFriendRelation(normalizedAuthorId);
      if (requestId !== articleRequestId) return;
      authorRelation.value = Number.isFinite(Number(relation)) ? Number(relation) : -1;
    } catch (error) {
      console.error('Failed to load author relation:', error);
    } finally {
      if (requestId === articleRequestId) authorActionLoading.value = false;
    }
  };

  const queryArticleRequest = async () => {
    const requestId = ++articleRequestId;
    const currentId = unref(articleIdRef);
    pending.clear();
    article.value = {};
    praiseStat.value = collectStat.value = 0;
    authorRelation.value = -1;
    currentUser.value = null;
    isSelfAuthor.value = false;
    authorActionLoading.value = false;
    loadFailed.value = false;
    if (!currentId) return;
    const result = await queryArticle(currentId).catch(() => null);
    if (requestId !== articleRequestId) return;
    if (!result) {
      loadFailed.value = true;
      return;
    }

    article.value = result;
    praiseStat.value = result.praiseStat;
    collectStat.value = result.collectStat;
    void loadAuthorContext(result.userId, requestId);

    try {
      const viewCount = await recordArticleBrowse(currentId);
      if (requestId === articleRequestId && Number.isSafeInteger(viewCount) && viewCount >= 0) {
        article.value.viewCount = viewCount;
      }
    } catch (error) {
      console.error('Failed to record browse:', error);
    }
  };

  const toggleReaction = (update, stat) => async () => {
    if (pending.has(update) || !article.value.id || !checkLogin()) return;
    const requestId = articleRequestId;
    pending.add(update);
    try {
      const value = await update(unref(articleIdRef));
      if (requestId !== articleRequestId) return;
      stat.value = value;
      if (update === updateCollection) {
        if (value === 0) notify.warning('取消收藏');
        else notify.success('收藏成功');
      }
    } catch {
      // The request interceptor displays the failure.
    } finally {
      if (requestId === articleRequestId) pending.delete(update);
    }
  };

  const togglePanel = (type) => {
    showRightPanel.value = activePanel.value !== type || !showRightPanel.value;
    activePanel.value = type;
  };

  const handleFollow = async () => {
    if (!checkLogin()) return;

    const authorId = Number(article.value?.userId);
    if (!authorId || isSelfAuthor.value || authorActionLoading.value) {
      return;
    }

    authorActionLoading.value = true;
    const requestId = articleRequestId;

    try {
      const message = authorRelation.value >= 0
        ? await unfollowUser(authorId)
        : await followUser(authorId);

      if (requestId !== articleRequestId) return;
      if (message) {
        notify.success(message);
      }

      await loadAuthorContext(authorId, requestId);
    } catch {
      // The request interceptor displays the failure.
    } finally {
      if (requestId === articleRequestId) authorActionLoading.value = false;
    }
  };

  let resizePointerX = 0;
  let resizeStartWidth = 0;
  let resizeMaxWidth = SIDEBAR_CONFIG.MAX_WIDTH;

  const startResize = (event) => {
    if (event.button !== 0) return;
    const panel = event.currentTarget.parentElement;
    resizePointerX = event.clientX;
    resizeStartWidth = panel.getBoundingClientRect().width;
    resizeMaxWidth = Math.min(SIDEBAR_CONFIG.MAX_WIDTH, panel.parentElement.clientWidth * 0.4);
    isResizing.value = true;
    document.addEventListener('mousemove', handleResize);
    document.addEventListener('mouseup', stopResize);
    window.addEventListener('blur', stopResize);
    document.body.style.cursor = 'col-resize';
    document.body.style.userSelect = 'none';
    event.preventDefault();
  };

  const handleResize = (event) => {
    const width = resizeStartWidth + resizePointerX - event.clientX;
    resizedSidebarWidth.value = Math.min(resizeMaxWidth, Math.max(SIDEBAR_CONFIG.MIN_WIDTH, width));
  };

  const stopResize = () => {
    if (!isResizing.value) return;
    isResizing.value = false;
    document.removeEventListener('mousemove', handleResize);
    document.removeEventListener('mouseup', stopResize);
    window.removeEventListener('blur', stopResize);
    document.body.style.cursor = '';
    document.body.style.userSelect = '';
  };

  onScopeDispose(() => {
    articleRequestId++;
    stopResize();
  });

  return {
    article,
    praiseStat,
    collectStat,
    activePanel,
    showRightPanel,
    currentUser,
    authorRelation,
    isSelfAuthor,
    authorActionLoading,
    rightSidebarWidth,
    isResizing,
    queryArticleRequest,
    loadFailed,
    handleLike: toggleReaction(updatePraise, praiseStat),
    handleComment: () => togglePanel(PANEL_TYPE.COMMENT),
    handleFavorite: toggleReaction(updateCollection, collectStat),
    handleFollow,
    openDefaultPanel: () => togglePanel(PANEL_TYPE.DEFAULT),
    startResize
  };
}
