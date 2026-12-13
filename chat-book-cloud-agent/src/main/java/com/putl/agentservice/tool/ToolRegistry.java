package com.putl.agentservice.tool;

import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

@Component
public class ToolRegistry {

    // 工作台工具经宿主审批后执行，不能注册成模型可直接调用的 Harness 工具。
    private static final Map<String, Registration> TOOLS = index();

    private static Map<String, Registration> index() {
        var tools = new TreeMap<String, Registration>();
        for (var group : List.of(PlanTools.registrations(), DraftTools.registrations(),
                EditorTools.registrations(), ArticleTools.registrations())) {
            for (var tool : group) {
                String name = tool.definition().name();
                if (name.isBlank() || tools.putIfAbsent(name, tool) != null) {
                    throw new IllegalStateException("工具名称为空或重复：" + name);
                }
            }
        }
        return Collections.unmodifiableMap(tools);
    }

    public List<Definition> definitions(Resources resources) {
        return TOOLS.values().stream().filter(tool -> tool.isAvailable(resources))
                .map(Registration::definition).toList();
    }

    public Definition require(String name) {
        return registration(name).definition();
    }

    Resource resourceOf(String name) {
        return registration(name).resource();
    }

    boolean returnsPlanDocument(String name) {
        var tool = name == null ? null : TOOLS.get(name);
        return tool != null && tool.resource() == Resource.PLAN_DOCUMENT;
    }

    public void requireAvailable(String name, Resources resources) {
        if (!isAvailable(name, resources)) {
            throw new IllegalArgumentException("当前会话的资源状态不支持此工具");
        }
    }

    boolean isAvailable(String name, Resources resources) {
        return registration(name).isAvailable(resources);
    }

    private static Registration registration(String name) {
        var tool = name == null ? null : TOOLS.get(name);
        if (tool == null) throw new IllegalArgumentException("此工具当前不可用");
        return tool;
    }

    static Registration register(Resource resource, String name, String title, String description,
                                 Predicate<Resources> available) {
        return new Registration(resource, new Definition(name, title, description), available);
    }

    enum Resource {
        PLAN_DOCUMENT, DRAFT, EDITOR, ARTICLE
    }

    record Registration(Resource resource, Definition definition, Predicate<Resources> available) {
        boolean isAvailable(Resources resources) {
            return resources != null && available.test(resources);
        }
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
