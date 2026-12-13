package com.putl.agentservice.tool;

import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;

/** 用户确认后向前端返回编辑器的打开目标。 */
@Component
public class EditorTools {

    public static final String OPEN_DRAFT_EDITOR = "open_draft_editor";

    Result open(DraftDetailDTO draft) {
        return new Result("已取得当前稿件 v" + draft.getCurrentVersionNo() + "，可在编辑器中打开。", draft);
    }
}
