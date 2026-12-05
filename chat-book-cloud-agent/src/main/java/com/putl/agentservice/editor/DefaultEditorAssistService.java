package com.putl.agentservice.editor;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.EditorAssistTask;
import com.putl.agentservice.model.dto.EditorAssistRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.tool.DraftTools;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;

@Service
public class DefaultEditorAssistService implements EditorAssistService {

    private static final String REPLACE_DRAFT = "REPLACE_DRAFT";
    private static final String REPLACE_SELECTION = "REPLACE_SELECTION";
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_SUMMARY_LENGTH = 1200;
    private static final int MAX_CONTENT_LENGTH = 16000;
    private static final int MAX_SELECTED_TEXT_LENGTH = 4000;
    private static final int MAX_INSTRUCTION_LENGTH = 1000;

    private final ModelTaskExecutor executionEngine;
    private final EditorAssistTask articleEditorAssistTask;
    private final EditorConversation conversations;
    private final NotebookSummaryStore notebooks;
    private final PlanDocumentService documents;

    public DefaultEditorAssistService(ModelTaskExecutor executionEngine,
                                      EditorAssistTask articleEditorAssistTask, EditorConversation conversations,
                                      NotebookSummaryStore notebooks, PlanDocumentService documents) {
        this.executionEngine = executionEngine;
        this.articleEditorAssistTask = articleEditorAssistTask;
        this.conversations = conversations;
        this.notebooks = notebooks;
        this.documents = documents;
    }

    @Override
    public EditorAssistResponse assist(String userId, EditorAssistRequest request) {
        EditorAssistRequest safeRequest = request == null ? new EditorAssistRequest() : request;
        var session = conversations.openTurn(userId, safeRequest.getArticleId(), safeRequest.getSessionId(), safeRequest.getTitle());
        Integer sessionId = session.getId();
        String mode = normalizeMode(safeRequest.getMode());
        String target = normalizeApplyTarget(safeRequest.getApplyTarget());
        boolean chatOnly = "CHAT".equals(mode) || "CHAT_ONLY".equals(target);
        boolean replaceDraft = !chatOnly && REPLACE_DRAFT.equals(target);
        String instruction = resolveUserInstruction(safeRequest);
        var context = ModelTaskContext.builder()
                .instruction(buildInstruction(safeRequest, instruction, chatOnly ? "CHAT" : mode,
                        chatOnly ? "CHAT_ONLY" : target))
                .currentTitle(clip(safeRequest.getTitle(), MAX_TITLE_LENGTH))
                .currentSummary(clip(safeRequest.getSummary(), MAX_SUMMARY_LENGTH))
                .currentContent(replaceDraft ? defaultText(safeRequest.getContent())
                        : clip(safeRequest.getContent(), MAX_CONTENT_LENGTH))
                .messages(conversations.recent(sessionId))
                .notebookSummary(notebooks.getNotebook(sessionId))
                .writingPlan(PlanDocumentService.forWriting(documents.current(sessionId, userId).markdown()));
        AiInvocationResult<EditorAssistResponse> invocation = executionEngine.execute(
                articleEditorAssistTask, context.build());
        if (invocation == null || invocation.getData() == null) {
            return EditorAssistResponse.builder()
                    .sessionId(sessionId)
                    .reply("这次没有拿到可应用的编辑结果，请换一种说法再试一次。")
                    .result("")
                    .build();
        }
        var raw = invocation.getData();
        String result = chatOnly ? "" : defaultText(raw.getResult()).trim();
        String reply = defaultText(raw.getReply()).trim();
        String tool = null;
        if (!chatOnly && REPLACE_SELECTION.equals(target)) {
            var call = raw.getToolCall();
            result = "";
            if (call != null && DraftTools.PRECISE_EDIT_DRAFT.equals(call.name())) {
                try {
                    result = new PreciseDraftEdit(call.originalText(), call.replacement())
                            .replaceSelection(safeRequest.getSelectedText());
                    tool = DraftTools.PRECISE_EDIT_DRAFT;
                } catch (IllegalArgumentException mismatch) {
                    reply = mismatch.getMessage() + "，请重新生成。";
                }
            } else {
                reply = "这次没有收到精确修改工具的返回，请重新生成。";
            }
        }
        if (!StringUtils.hasText(reply)) {
            reply = StringUtils.hasText(result) ? "已生成候选修改，可以在编辑器中查看。"
                    : "这次没有生成有效回复，请换一种说法再试试。";
        }
        var response = EditorAssistResponse.builder().sessionId(sessionId).reply(reply).result(result).tool(tool)
                .build();
        conversations.saveTurn(sessionId, instruction, response, invocation);
        return response;
    }

    private String buildInstruction(EditorAssistRequest request, String instruction, String mode, String target) {
        StringBuilder builder = new StringBuilder();
        builder.append("任务模式: ")
                .append(mode)
                .append('\n');
        builder.append("应用目标: ")
                .append(target)
                .append('\n');
        builder.append("用户要求:\n")
                .append(instruction)
                .append('\n');
        if (REPLACE_DRAFT.equals(target)) {
            builder.append("\n当前正文以 HTML 提供。按照要求修改整篇草稿，result 必须是从开头到结尾的完整正文。\n");
        } else {
            builder.append("\n当前选中文本:\n")
                    .append(resolveSelectedText(request.getSelectedText(), target))
                    .append('\n');
        }
        return builder.toString();
    }

    private String resolveUserInstruction(EditorAssistRequest request) {
        String instruction = clip(request.getInstruction(), MAX_INSTRUCTION_LENGTH);
        if (StringUtils.hasText(instruction)) {
            return instruction;
        }
        if ("CONTINUE".equals(normalizeMode(request.getMode()))) {
            return "请紧接当前光标位置自然续写，延续现有语气、结构和信息密度，优先生成 1 到 3 段可直接接入正文的内容。";
        }
        return "请根据当前上下文完成一次可直接应用到正文的局部改写。";
    }

    private String resolveSelectedText(String value, String target) {
        String selected = REPLACE_SELECTION.equals(target)
                ? defaultText(value) : clip(value, MAX_SELECTED_TEXT_LENGTH);
        return StringUtils.hasText(selected) ? selected : "(当前没有选中文本)";
    }

    private String normalizeMode(String value) {
        String normalized = defaultText(value).trim().toUpperCase(Locale.ROOT);
        if ("CHAT".equals(normalized)) {
            return "CHAT";
        }
        return "CONTINUE".equals(normalized) ? "CONTINUE" : "EDIT";
    }

    private String normalizeApplyTarget(String value) {
        String normalized = defaultText(value).trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "CHAT_ONLY" -> "CHAT_ONLY";
            case REPLACE_DRAFT, REPLACE_SELECTION, "APPEND_TO_END" -> normalized;
            default -> "INSERT_AT_CURSOR";
        };
    }

    private String clip(String value, int maxLength) {
        String normalized = defaultText(value).trim();
        if (normalized.length() <= maxLength) {
            return normalized;
        }
        return normalized.substring(0, Math.max(0, maxLength)) + "...";
    }

    private String defaultText(String value) {
        return value == null ? "" : value;
    }
}
