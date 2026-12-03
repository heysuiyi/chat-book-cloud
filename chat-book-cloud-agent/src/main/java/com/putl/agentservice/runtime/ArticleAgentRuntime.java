package com.putl.agentservice.runtime;

import com.putl.agentservice.client.ArticleAiGateway;
import com.putl.agentservice.client.engine.StreamingControl;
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

    public ArticleAgentRuntime(AgentSceneRouter sceneRouter, ArticleAiGateway modelTasks) {
        this.sceneRouter = sceneRouter;
        this.modelTasks = modelTasks;
    }

    /**
     * 根据本轮用户输入和当前记事本执行一次聊天任务。
     * 路由中的成稿建议供界面展示，首稿生成由独立命令触发。
     *
     * @param session 当前会话，用于确定场景基线
     * @param messages 按时间排序的消息窗口，包含本轮已记录的用户消息
     * @param notebook 当前记事本摘要
     * @param draft 已关联的草稿详情，无草稿上下文时为空
     * @param chunkConsumer 模型增量的接收方，为空时使用同步请求
     * @param control 当前任务的取消信号
     * @return 本轮路由和完整模型回复，增量仅用于预览
     * @throws RuntimeException 模型请求、解析失败或任务取消
     */
    public ChatTurn chat(AgentSessionDO session,
                         List<AgentMessageDO> messages,
                         NotebookSummary notebook,
                         DraftDetailDTO draft,
                         Consumer<String> chunkConsumer,
                         StreamingControl control) {
        SceneDecision scene = sceneRouter.route(session, messages, notebook, draft != null);
        AiInvocationResult<AgentAssistantMessage> reply = modelTasks.chat(
                messages,
                notebook,
                scene.getCurrentScene(),
                draft == null ? null : draft.getTitle(),
                draft == null ? null : draft.getSummary(),
                draft == null ? null : draft.getContent(),
                chunkConsumer,
                control);
        return new ChatTurn(scene, reply);
    }

    /**
     * 执行显式发起的首稿生成任务。
     *
     * @param messages 按时间排序的会话材料
     * @param notebook 本次生成使用的记事本摘要
     * @param chunkConsumer 模型增量的接收方，为空时使用同步请求
     * @param control 当前任务的取消信号
     * @return 待服务层校验并保存的完整草稿数据
     * @throws RuntimeException 模型请求、解析失败或任务取消
     */
    public AiInvocationResult<ArticleDraftResult> generateDraft(List<AgentMessageDO> messages,
                                                                NotebookSummary notebook,
                                                                Consumer<String> chunkConsumer,
                                                                StreamingControl control) {
        return modelTasks.generateDraft(messages, notebook, chunkConsumer, control);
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
