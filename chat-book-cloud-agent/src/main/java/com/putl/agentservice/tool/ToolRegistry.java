package com.putl.agentservice.tool;

import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.runtime.tool.ToolCatalog;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Predicate;

@Component
public class ToolRegistry {

    // 各资源持有工具定义。注册表负责合并目录，并让曝光与调用复用同一套条件。
    private static final ToolCatalog<Registration, Resources> TOOLS = new ToolCatalog<>(
            List.of(PlanTools.registrations(), DraftTools.registrations(), EditorTools.registrations(),
                    ArticleTools.registrations()).stream().flatMap(List::stream).toList(),
            tool -> tool.definition().name(), (tool, resources) -> tool.available().test(resources));

    public List<Definition> definitions(Resources resources) {
        return TOOLS.visible(resources).stream().map(Registration::definition).toList();
    }

    public Definition require(String name) {
        return registration(name).definition();
    }

    Resource resourceOf(String name) {
        return registration(name).resource();
    }

    boolean returnsPlanDocument(String name) {
        return TOOLS.lookup(name).map(Registration::resource).orElse(null) == Resource.PLAN_DOCUMENT;
    }

    public void requireAvailable(String name, Resources resources) {
        if (!isAvailable(name, resources)) {
            throw new IllegalArgumentException("当前会话的资源状态不支持此工具");
        }
    }

    boolean isAvailable(String name, Resources resources) {
        registration(name); // 保留未知工具与当前不可用两种业务错误。
        return TOOLS.resolve(name, resources).isPresent();
    }

    private static Registration registration(String name) {
        return TOOLS.lookup(name).orElseThrow(() -> new IllegalArgumentException("此工具当前不可用"));
    }

    static Registration register(Resource resource, String name, String title, String description,
                                 Predicate<Resources> available) {
        return new Registration(resource, new Definition(name, title, description), available);
    }

    enum Resource {
        PLAN_DOCUMENT, DRAFT, EDITOR, ARTICLE
    }

    record Registration(Resource resource, Definition definition, Predicate<Resources> available) {
    }

    public record Definition(String name, String title, String description) {
    }

    /** 创作会话在本轮拥有的资源。hasArticle 表示已解析到编辑器和发布接口使用的文章 ID。 */
    public record Resources(boolean hasPlan, DraftState draftState, boolean hasArticle) {
        static Resources forPlan(PlanDocumentService.SessionPlan plan) {
            var state = plan.draftBound() ? DraftState.UNAVAILABLE : DraftState.UNBOUND;
            return new Resources(!plan.document().markdown().isBlank(), state, false);
        }

        static Resources forDraft(DraftDetailDTO draft, boolean hasPlan) {
            return new Resources(hasPlan, DraftState.fromArticleStatus(draft.getStatus()), draft.getArticleId() != null);
        }

        boolean canCreateDraft() {
            return draftState == DraftState.UNBOUND;
        }

        boolean canWritePlan() {
            // 计划随会话的首次绑定锁定，即使稿件下架、删除或暂时无法读取。
            return draftState == DraftState.UNBOUND;
        }

        boolean canReadDraft() {
            return draftState.isReadable();
        }

        boolean canEditDraft() {
            return draftState == DraftState.DRAFT;
        }

        boolean canManageUnpublishedArticle() {
            // 编辑器可以保存已下架文章，Agent 的候选稿采用流程只接受草稿状态。
            return hasArticle && (canEditDraft() || draftState == DraftState.UNPUBLISHED);
        }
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
