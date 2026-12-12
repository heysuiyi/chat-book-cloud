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
import online.putl.harness.core.ActionLoop;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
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
                .routeAffinity(new java.util.concurrent.atomic.AtomicReference<>())
                .linkedDraft(linkedDraft)
                .toolResources(toolResources);
        // 只允许一次读稿动作。渠道亲和贯穿整轮，每次模型调用仍创建独立的流式预览。
        var replies = new ArrayList<AiInvocationResult<AgentAssistantMessage>>(2);
        return ActionLoop.<DraftLookup, ChatTurn>run(2, step -> {
            var prior = step.observations();
            if (!prior.isEmpty()) {
                context.draftReadObservation(DraftReadObservation.from(prior.get(0).draft()));
            }
            var reply = modelTasks.chat(context.build(), startPreview.get(), control);
            replies.add(reply);
            if (!requestsDraftRead(reply.getData())) {
                return ActionLoop.finish(completeChat(scene, replies, prior));
            }
            return ActionLoop.invoke(AgentMessageTypeConstants.READ_CURRENT_DRAFT, () -> {
                control.throwIfCancelled();
                DraftDetailDTO draft = linkedDraft ? readDraft.get() : null;
                control.throwIfCancelled();
                return new DraftLookup(draft);
            });
        }, (stop, reads) -> {
            // 模型重复要求读稿时，保留末轮的模型、窗口和计费信息，替换对用户的回复。
            replies.get(replies.size() - 1).setData(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content("这次无法继续读取稿件。你可以贴出希望讨论的段落。").build());
            return completeChat(scene, replies, reads);
        });
    }

    private record DraftLookup(DraftDetailDTO draft) {}

    private ChatTurn completeChat(SceneDecision scene, List<AiInvocationResult<AgentAssistantMessage>> replies,
                                  List<DraftLookup> reads) {
        var reply = replies.get(replies.size() - 1);
        if (reads.isEmpty()) return new ChatTurn(scene, reply, false, null);
        var first = replies.get(0);
        reply.setTokenInput(sum(first.getTokenInput(), reply.getTokenInput()));
        reply.setTokenOutput(sum(first.getTokenOutput(), reply.getTokenOutput()));
        reply.setLatencyMs(sum(first.getLatencyMs(), reply.getLatencyMs()));
        return new ChatTurn(scene, reply, true, reads.get(0).draft());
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
     * @param plan 调用方准备的写作素材快照，可取自当前计划文档
     * @param chunkConsumer 模型增量的接收方，为空时使用同步请求
     * @param control 当前任务的取消信号
     * @return 待服务层校验并保存的完整草稿数据
     * @throws RuntimeException 模型请求、解析失败或任务取消
     */
    public AiInvocationResult<ArticleDraftResult> generateDraft(WritingPlan plan,
                                                                Consumer<String> chunkConsumer,
                                                                StreamingControl control) {
        return generateDraft(plan, null, chunkConsumer, control);
    }

    public AiInvocationResult<ArticleDraftResult> generateDraft(WritingPlan plan, AgentModelSelection modelSelection,
                                                                Consumer<String> chunkConsumer, StreamingControl control) {
        return modelTasks.generateDraft(ModelTaskContext.builder()
                .writingPlan(plan)
                .modelSelection(modelSelection)
                .runtimeInstructions("当前为写作状态，本轮任务为首稿生成。参考本次计划或写作素材完成文章，保留其目标、"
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
        return summarize(messages, summary, notebook, modelSelection, StreamingControl.noop());
    }

    public NotebookSummary summarize(List<AgentMessageDO> messages, NotebookSummary summary, WritingNotebook notebook,
                                     AgentModelSelection modelSelection, StreamingControl control) {
        String instructions = notebook.mode() == NotebookMode.CHAT
                ? "本轮任务是记录写作讨论。outline 仅记录用户提出或明确认可的结构；"
                    + "尚未讨论结构时保持为空。summary 记录已达成的共识和下一项待讨论的内容。"
                : "本轮任务是跟踪草稿编辑。更新 editingTargets 和 summary，记录最新修改要求与完成进度。";
        var context = ModelTaskContext.builder()
                .messages(messages)
                .notebookSummary(summary)
                .writingPlan(notebook.plan())
                .modelSelection(modelSelection)
                .runtimeInstructions(instructions)
                .build();
        return (control == StreamingControl.noop() ? modelTasks.summarizeNotebook(context)
                : modelTasks.summarizeNotebook(context, control)).getData();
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
