package com.putl.agentservice.runtime;

import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 写作记事本的运行边界。
 * 聊天入口由模型根据上下文回复或提出动作，显式的写作入口负责生成首稿。
 * 本层接收调用方准备好的上下文，返回模型结果和场景决策。
 * 会话、消息和草稿的读取、写入及流式协议由服务层负责。
 */
@Component
public class WritingAgentRuntime {

    private final ChatSceneRouter sceneRouter;
    private final ModelTaskGateway modelTasks;
    private final DraftRewriteLoop rewriteLoop;

    public WritingAgentRuntime(ChatSceneRouter sceneRouter, ModelTaskGateway modelTasks, DraftRewriteLoop rewriteLoop) {
        this.sceneRouter = sceneRouter;
        this.modelTasks = modelTasks;
        this.rewriteLoop = rewriteLoop;
    }

    /**
     * 用同一任务处理每条用户消息。场景元数据服务于现有工作台，首稿生成由独立命令触发。
     *
     * @param session 当前会话，用于确定场景基线
     * @param messages 按时间排序的消息窗口，包含本轮已记录的用户消息
     * @param notebook 当前记事本摘要
     * @param writingNotebook 进入本轮时读取的持久化状态及计划版本
     * @param readDraft 从当前会话读取已校验归属的稿件
     * @param modelSelection 用户本轮所选厂商、模型和思考档位
     * @param startPreview 每次模型调用开始时创建独立的流式增量接收方
     * @param control 当前任务的取消信号
     * @return 本轮路由和完整模型回复，增量仅用于预览
     * @throws RuntimeException 模型请求、解析失败或任务取消
     */
    public ChatTurn chat(AgentSessionDO session,
                         List<AgentMessageDO> messages,
                         NotebookSummary notebook,
                         WritingNotebook writingNotebook,
                         Supplier<DraftDetailDTO> readDraft,
                         AgentModelSelection modelSelection,
                         Supplier<Consumer<String>> startPreview,
                         com.putl.agentservice.tool.ToolRegistry.Resources toolResources,
                         StreamingControl control) {
        boolean linkedDraft = session.getTargetDraftId() != null && session.getTargetDraftId() > 0;
        SceneDecision scene = sceneRouter.chatState(session, notebook, linkedDraft);
        var context = ModelTaskContext.builder()
                .messages(messages)
                .notebookSummary(notebook)
                .writingPlan(writingNotebook.plan())
                .modelSelection(modelSelection)
                .linkedDraft(linkedDraft)
                .toolResources(toolResources)
                .canProposeOutline(writingNotebook.mode() == NotebookMode.CHAT && session.getTargetDraftId() == null);
        var firstReply = modelTasks.chat(context.build(), startPreview.get(), control);
        if (!requestsDraftRead(firstReply.getData())) {
            return new ChatTurn(scene, firstReply, false, null);
        }

        control.throwIfCancelled();
        DraftDetailDTO draft = linkedDraft ? readDraft.get() : null;
        control.throwIfCancelled();
        // 每轮只提供一次读取结果，防止反复读取或跨版本拼接。
        var finalReply = modelTasks.chat(context.draftReadObservation(DraftReadObservation.from(draft)).build(),
                startPreview.get(), control);
        if (requestsDraftRead(finalReply.getData())) {
            finalReply.setData(AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TEXT)
                    .content("这次无法继续读取稿件。你可以贴出希望讨论的段落。").build());
        }
        finalReply.setTokenInput(sum(firstReply.getTokenInput(), finalReply.getTokenInput()));
        finalReply.setTokenOutput(sum(firstReply.getTokenOutput(), finalReply.getTokenOutput()));
        finalReply.setLatencyMs(sum(firstReply.getLatencyMs(), finalReply.getLatencyMs()));
        return new ChatTurn(scene, finalReply, true, draft);
    }

    private boolean requestsDraftRead(AgentAssistantMessage reply) {
        return reply != null && AgentMessageTypeConstants.READ_CURRENT_DRAFT.equals(reply.getMessageType());
    }

    private Integer sum(Integer first, Integer second) {
        return first == null || second == null ? null : first + second;
    }

    /**
     * 执行显式发起的首稿生成任务。
     *
     * @param plan 调用方已校验版本的冻结计划。它是本次首稿的唯一素材输入
     * @param chunkConsumer 模型增量的接收方，为空时使用同步请求
     * @param control 当前任务的取消信号
     * @return 待服务层校验并保存的完整草稿数据
     * @throws RuntimeException 模型请求、解析失败或任务取消
     */
    public AiInvocationResult<ArticleDraftResult> generateDraft(WritingPlan plan,
                                                                Consumer<String> chunkConsumer,
                                                                StreamingControl control) {
        return modelTasks.generateDraft(ModelTaskContext.builder()
                .writingPlan(plan)
                .runtimeInstructions("当前为写作状态，本轮任务为首稿生成。按已确认的计划完成文章，保留其目标、"
                        + "目标读者、结构和风格。待确认问题不得写成确定的事实。使用任务指定的 JSON 格式。")
                .build(), chunkConsumer, control);
    }

    /** 在保存前预览同一批项目证据支撑的候选，校验及生命周期由业务适配器处理。 */
    public ArticleDraftResult generateProjectCandidate(WritingPlan plan, List<Evidence> evidence) {
        var response = modelTasks.generateDraft(ModelTaskContext.builder()
                .writingPlan(plan)
                .reviewEvidence(evidence)
                .build(), null, StreamingControl.noop());
        ArticleDraftResult candidate = response == null ? null : response.getData();
        String invalid = DraftRewriteLoop.invalidCandidate(candidate);
        if (invalid != null) {
            throw new IllegalStateException(invalid);
        }
        return candidate;
    }

    /**
     * 按任务种类编辑当前草稿。润色只发起一次模型请求，复杂改写交给有上限的循环。
     * 返回的是候选内容，保存与采用由调用方在基准版本仍有效时执行。
     *
     * @param base 已验证归属和基准版本的草稿快照
     * @param instruction 用户的写作请求
     * @param mode 所选编辑任务类型
     * @return 满足写入条件的候选全文
     * @throws IllegalStateException 模型调用失败、候选无效或改写未通过校验
     */
    public ArticleDraftResult editDraft(DraftDetailDTO base, String instruction, DraftEditMode mode) {
        if (mode == DraftEditMode.REWRITE) {
            ArticleDraftResult original = new ArticleDraftResult(base.getTitle(), base.getSummary(), base.getContent());
            return rewriteLoop.rewrite(original, base.getCurrentVersionNo(), instruction);
        }
        AiInvocationResult<ArticleDraftResult> response = modelTasks.optimizeDraft(ModelTaskContext.builder()
                .currentTitle(base.getTitle())
                .currentSummary(base.getSummary())
                .currentContent(base.getContent())
                .instruction(instruction)
                .runtimeInstructions("当前为写作状态，本轮任务为单次润色。只调整用户指定的措辞和范围，保留其他内容。")
                .build());
        ArticleDraftResult candidate = response == null ? null : response.getData();
        String invalid = DraftRewriteLoop.invalidCandidate(candidate);
        if (invalid != null) {
            throw new IllegalStateException(invalid);
        }
        return candidate;
    }

    /**
     * 按当前模式整理本轮共享记忆。
     *
     * @param messages 本轮可用的对话窗口
     * @param summary 原有记事本摘要
     * @param notebook 整理开始时的状态和版本快照
     * @param modelSelection 同一聊天运行的模型配置
     * @return 刷新后的摘要
     */
    public NotebookSummary summarize(List<AgentMessageDO> messages, NotebookSummary summary,
                                     WritingNotebook notebook, AgentModelSelection modelSelection) {
        String instructions = notebook.mode() == NotebookMode.CHAT
                ? "本轮任务是记录写作讨论。outline 仅记录用户提出或明确认可的结构；"
                    + "尚未讨论结构时保持为空。summary 记录已达成的共识和下一项待讨论的内容。"
                : "本轮任务是跟踪草稿编辑。更新 editingTargets 和 summary，记录最新修改要求与完成进度。";
        return modelTasks.summarizeNotebook(ModelTaskContext.builder()
                .messages(messages)
                .notebookSummary(summary)
                .writingPlan(notebook.plan())
                .modelSelection(modelSelection)
                .runtimeInstructions(instructions)
                .build()).getData();
    }

    /**
     * 在用户主动请求时，根据已讨论的方向生成大纲。
     */
    public WritingPlan generatePlan(List<AgentMessageDO> messages, NotebookSummary summary,
                                    WritingNotebook notebook, AgentModelSelection modelSelection) {
        NotebookSummary result = modelTasks.summarizeNotebook(ModelTaskContext.builder()
                .messages(messages)
                .notebookSummary(summary)
                .writingPlan(notebook.plan())
                .modelSelection(modelSelection)
                .runtimeInstructions("""
                        本轮任务是生成大纲。用户已主动发起 Plan，生成结果将交给用户编辑和确认。
                        从对话和记事本中提取写作目标、已知读者、素材和约束。重新生成时，以已保存计划为起点，
                        按用户最新要求更新相关部分；由用户确认过且未要求修改的部分继续沿用。
                        outline 按阅读顺序组织。每项写一个章节标题，并用短句说明该节要回答的问题或使用的素材。
                        示例：通勤路线怎么选——比较直达路线与有独立车道的路线，说明各自适用的路况。
                        仍需核实的关键问题写入 openQuestions。缺少读者信息时 audience 留空。
                        仅有问候或泛泛的写作意愿时，返回空 goal 和空 outline，交给用户补充主题。
                        """)
                .build()).getData();
        if (result == null || result.getGoal() == null || result.getGoal().isBlank()) {
            throw new IllegalArgumentException("请先在对话中聊清楚想写的主题，再生成大纲");
        }
        WritingPlan plan = WritingPlan.fromNotebook(result);
        if (plan.outline().isEmpty()) {
            throw new IllegalStateException("本次未生成有效大纲，请重试");
        }
        return plan;
    }

    /**
     * 把路由结果合入摘要，生成供调用方持久化的记事本。
     *
     * @param notebook 更新后的摘要，摘要刷新失败时可使用旧快照
     * @param scene 本次运行的场景决策
     * @param hasDraft 当前是否有可用草稿上下文
     * @return 携带场景信息的记事本摘要
     */
    public NotebookSummary updateNotebook(NotebookSummary notebook, SceneDecision scene, boolean hasDraft) {
        return sceneRouter.applyDecision(notebook, scene, hasDraft);
    }

    /**
     * 根据本轮最终记事本计算呈现给用户的场景信息。
     *
     * @param scene 本次执行时的场景决策
     * @param notebook 本轮完成时的记事本摘要
     * @param hasDraft 当前是否有可用草稿上下文
     * @return 本轮场景、建议的下一场景和助手动作
     */
    public SceneDecision completeTurn(SceneDecision scene, NotebookSummary notebook, boolean hasDraft) {
        return sceneRouter.finalizeDecision(scene, notebook, hasDraft);
    }

    /**
     * 在首稿已成功保存后计算进入编辑的场景决策。
     *
     * @param notebook 当前记事本摘要
     * @return 首稿完成后的决策，供调用方更新记事本和界面
     */
    public SceneDecision draftSaved(NotebookSummary notebook) {
        return sceneRouter.draftGeneratedDecision(notebook);
    }

    /** 读取过但稿件不可用时，draftRead 为 true，draft 为空。 */
    public record ChatTurn(SceneDecision scene, AiInvocationResult<AgentAssistantMessage> reply,
                           boolean draftRead, DraftDetailDTO draft) {
    }
}
