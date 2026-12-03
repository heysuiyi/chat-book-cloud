package com.putl.agentservice.runtime;

import com.putl.agentservice.client.ArticleAiGateway;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.service.impl.AgentSceneRouter;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * 写作记事本的运行边界。
 * 聊天入口根据上下文选任务，显式的写作入口负责生成首稿。
 * 本层接收调用方准备好的上下文，返回模型结果和场景决策。
 * 会话、消息和草稿的读取、写入及流式协议由服务层负责。
 */
@Component
public class ArticleAgentRuntime {

    private final AgentSceneRouter sceneRouter;
    private final ArticleAiGateway modelTasks;
    private final DraftRewriteLoop rewriteLoop;

    public ArticleAgentRuntime(AgentSceneRouter sceneRouter, ArticleAiGateway modelTasks, DraftRewriteLoop rewriteLoop) {
        this.sceneRouter = sceneRouter;
        this.modelTasks = modelTasks;
        this.rewriteLoop = rewriteLoop;
    }

    /**
     * 根据本轮用户输入和当前记事本执行一次聊天任务。
     * 路由中的成稿建议供界面展示，首稿生成由独立命令触发。
     *
     * @param session 当前会话，用于确定场景基线
     * @param messages 按时间排序的消息窗口，包含本轮已记录的用户消息
     * @param notebook 当前记事本摘要
     * @param writingNotebook 进入本轮时读取的持久化状态及计划版本
     * @param draft 已关联的草稿详情，无草稿上下文时为空
     * @param modelSelection 用户本轮所选厂商、模型和思考档位
     * @param chunkConsumer 模型增量的接收方，为空时使用同步请求
     * @param control 当前任务的取消信号
     * @return 本轮路由和完整模型回复，增量仅用于预览
     * @throws RuntimeException 模型请求、解析失败或任务取消
     */
    public ChatTurn chat(AgentSessionDO session,
                         List<AgentMessageDO> messages,
                         NotebookSummary notebook,
                         WritingNotebook writingNotebook,
                         DraftDetailDTO draft,
                         AgentModelSelection modelSelection,
                         Consumer<String> chunkConsumer,
                         StreamingControl control) {
        SceneDecision scene = sceneRouter.route(session, messages, notebook, draft != null);
        String instructions = writingNotebook.mode() == NotebookMode.CHAT
                ? "当前为聊天状态。帮助用户澄清写作目标、读者、素材和大纲，优先追问会改变文章方向的缺口。"
                : "当前为写作状态。围绕已确认的计划和现有草稿讨论修改，明确拟修改的范围。";
        AiInvocationResult<AgentAssistantMessage> reply = modelTasks.chat(ArticleAiContext.builder()
                .messages(messages)
                .notebookSummary(notebook)
                .writingPlan(writingNotebook.plan())
                .modelSelection(modelSelection)
                .sceneType(scene.getCurrentScene())
                .currentTitle(draft == null ? null : draft.getTitle())
                .currentSummary(draft == null ? null : draft.getSummary())
                .currentContent(draft == null ? null : draft.getContent())
                .runtimeInstructions(instructions)
                .build(), chunkConsumer, control);
        return new ChatTurn(scene, reply);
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
        return modelTasks.generateDraft(ArticleAiContext.builder()
                .writingPlan(plan)
                .runtimeInstructions("当前为写作状态，本轮任务为首稿生成。按已确认的计划完成文章，保留其目标、"
                        + "目标读者、结构和风格。待确认问题不得写成确定的事实。使用任务指定的 JSON 格式。")
                .build(), chunkConsumer, control);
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
        AiInvocationResult<ArticleDraftResult> response = modelTasks.optimizeDraft(ArticleAiContext.builder()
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
     * 按当前模式整理本轮记事本候选。已有计划是结构化字段的基线。
     *
     * @param messages 本轮可用的对话窗口
     * @param summary 原有记事本摘要
     * @param notebook 整理开始时的状态和版本快照
     * @param modelSelection 同一聊天运行的模型配置
     * @return 刷新后的摘要，调用方决定是否提交为新计划版本
     */
    public NotebookSummary summarize(List<AgentMessageDO> messages, NotebookSummary summary,
                                     WritingNotebook notebook, AgentModelSelection modelSelection) {
        String instructions = notebook.mode() == NotebookMode.CHAT
                ? "当前为聊天状态，本轮任务为更新写作计划。已有计划是用户可编辑的基线。"
                    + "只依据用户已经确认的信息。只有新消息提供了新信息或明确要求更改时才更新已有字段。目标读者不明确时 audience 留空。"
                : "当前为写作状态，本轮任务为记录草稿编辑进度和最新的修改要求。";
        return modelTasks.summarizeNotebook(ArticleAiContext.builder()
                .messages(messages)
                .notebookSummary(summary)
                .writingPlan(notebook.plan())
                .modelSelection(modelSelection)
                .runtimeInstructions(instructions)
                .build()).getData();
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

    /**
     * 聊天任务的运行结果。
     *
     * @param scene 模型调用前确定的路由
     * @param reply 模型调用完成后解析出的回复和统计信息
     */
    public record ChatTurn(SceneDecision scene, AiInvocationResult<AgentAssistantMessage> reply) {
    }
}
