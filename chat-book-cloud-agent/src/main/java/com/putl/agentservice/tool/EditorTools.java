package com.putl.agentservice.tool;

import com.putl.agentservice.tool.ToolRegistry.Resources;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.tool.ToolRegistry.Resource.EDITOR;
import static com.putl.agentservice.tool.ToolRegistry.register;

/** 用户确认后向前端返回编辑器的打开目标。 */
@Component
public class EditorTools {

    public static final String OPEN_DRAFT_EDITOR = "open_draft_editor";

    static List<ToolRegistry.Registration> registrations() {
        return List.of(register(EDITOR, OPEN_DRAFT_EDITOR, "在编辑器中打开草稿",
                "经作者确认后，打开当前会话关联的稿件。", Resources::canManageUnpublishedArticle));
    }

    Result open(DraftDetailDTO draft) {
        return new Result("已取得当前稿件 v" + draft.getCurrentVersionNo() + "，可在编辑器中打开。", draft);
    }
}
