package com.putl.agentservice.workspace;

import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.articleservice.api.dto.DraftDetailDTO;

/** 创作会话在本轮拥有的资源。hasArticle 表示已解析到编辑器和发布接口使用的文章 ID。 */
public record WritingResources(boolean hasPlan, DraftState draftState, boolean hasArticle, DraftVersion version) {
    public WritingResources(boolean hasPlan, DraftState draftState, boolean hasArticle) {
        this(hasPlan, draftState, hasArticle, null);
    }

    /** 由服务端预检或本轮读稿确定，不接受模型提供的目标或版本。 */
    public record DraftVersion(Integer draftId, Integer versionNo) {}

    public static WritingResources forPlan(PlanDocumentService.SessionPlan plan) {
        var state = plan.draftBound() ? DraftState.UNAVAILABLE : DraftState.UNBOUND;
        return new WritingResources(!plan.document().markdown().isBlank(), state, false);
    }

    public static WritingResources forDraft(DraftDetailDTO draft, boolean hasPlan) {
        return new WritingResources(hasPlan, DraftState.fromArticleStatus(draft.getStatus()), draft.getArticleId() != null,
                new DraftVersion(draft.getDraftId(), draft.getCurrentVersionNo()));
    }

    public WritingResources afterRead(DraftDetailDTO draft) {
        return draft == null ? new WritingResources(hasPlan, DraftState.UNAVAILABLE, false) : forDraft(draft, hasPlan);
    }

    boolean canCreateDraft() {
        return draftState == DraftState.UNBOUND;
    }

    boolean canWritePlan() {
        // 计划随会话的首次绑定锁定，即使稿件下架、删除或暂时无法读取。
        return draftState == DraftState.UNBOUND;
    }

    public boolean canReadDraft() {
        return draftState.isReadable();
    }

    boolean canEditDraft() {
        return draftState == DraftState.DRAFT;
    }

    boolean canManageUnpublishedArticle() {
        // 编辑器可以保存已下架文章，Agent 的候选稿采用流程只接受草稿状态。
        return hasArticle && (canEditDraft() || draftState == DraftState.UNPUBLISHED);
    }

    public enum DraftState {
        UNBOUND, UNAVAILABLE, DRAFT, PENDING_REVIEW, PUBLISHED, UNPUBLISHED, DELETED;

        public boolean isReadable() {
            return switch (this) {
                case DRAFT, PENDING_REVIEW, PUBLISHED, UNPUBLISHED -> true;
                case UNBOUND, UNAVAILABLE, DELETED -> false;
            };
        }

        public static DraftState fromArticleStatus(String status) {
            if (status == null) {
                return UNAVAILABLE;
            }
            return switch (status) {
                case "DRAFT" -> DRAFT;
                case "PENDING_REVIEW" -> PENDING_REVIEW;
                case "PUBLISHED" -> PUBLISHED;
                case "UNPUBLISHED" -> UNPUBLISHED;
                case "DELETED" -> DELETED;
                default -> UNAVAILABLE;
            };
        }
    }
}
