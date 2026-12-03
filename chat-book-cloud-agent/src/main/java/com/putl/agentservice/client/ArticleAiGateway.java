package com.putl.agentservice.client;

import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.client.engine.StreamingControl;
import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.NotebookSummary;

import java.util.List;
import java.util.function.Consumer;

/**
 * 文章模型任务契约。调用方提供当前业务上下文，网关选择任务模板，
 * 通过单步执行引擎返回已解析的结果。会话、草稿和记事本的持久化由调用方负责。
 */
public interface ArticleAiGateway {

    /**
     * 按 Runtime 上下文执行聊天任务。
     * @param context 包含场景、消息、记事本、可选草稿及运行指令
     * @param chunkConsumer 可选文本增量回调
     * @param control 本轮取消信号
     * @return 完整的结构化助手回复
     */
    AiInvocationResult<AgentAssistantMessage> chat(ArticleAiContext context,
                                                   Consumer<String> chunkConsumer, StreamingControl control);

    /**
     * 生成指定计划的首稿。
     * @param context 包含已确认计划及首稿运行指令
     * @param chunkConsumer 可选文本增量回调
     * @param control 本轮取消信号
     * @return 待校验和持久化的首稿内容
     */
    AiInvocationResult<ArticleDraftResult> generateDraft(ArticleAiContext context,
                                                         Consumer<String> chunkConsumer, StreamingControl control);

    /**
     * 整理对话材料，生成完整的记事本候选。
     * @param context 包含消息、当前摘要、可选计划及整理指令
     * @return 更新后的候选摘要
     */
    AiInvocationResult<NotebookSummary> summarizeNotebook(ArticleAiContext context);

    /**
     * 按当前草稿快照和 Runtime 指令进行一次润色。
     * @param context 包含当前草稿内容、用户指令和写作任务提示
     * @return 可由调用方校验并保存的候选
     */
    AiInvocationResult<ArticleDraftResult> optimizeDraft(ArticleAiContext context);

    /**
     * 与 AI 进行对话交互
     *
     * @param messages        历史消息列表
     * @param notebookSummary  当前笔记本摘要上下文
     * @return AI 助手回复结果
     */
    AiInvocationResult<AgentAssistantMessage> chat(List<AgentMessageDO> messages, NotebookSummary notebookSummary);

    AiInvocationResult<AgentAssistantMessage> chat(List<AgentMessageDO> messages,
                                                   NotebookSummary notebookSummary,
                                                   AgentSceneType sceneType,
                                                   String currentTitle,
                                                   String currentSummary,
                                                   String currentContent);

    default AiInvocationResult<AgentAssistantMessage> chat(List<AgentMessageDO> messages,
                                                           NotebookSummary notebookSummary,
                                                           AgentSceneType sceneType,
                                                           String currentTitle,
                                                           String currentSummary,
                                                           String currentContent,
                                                           Consumer<String> chunkConsumer) {
        return chat(messages, notebookSummary, sceneType, currentTitle, currentSummary, currentContent,
                chunkConsumer, StreamingControl.noop());
    }

    /**
     * 执行指定场景的聊天任务，可把响应增量交给调用方预览。
     *
     * @param messages 按时间排序的本轮消息窗口
     * @param notebookSummary 当前记事本摘要
     * @param sceneType Runtime 选择的本轮场景
     * @param currentTitle 草稿标题，无草稿时为空
     * @param currentSummary 草稿摘要，无草稿时为空
     * @param currentContent 草稿正文，无草稿时为空
     * @param chunkConsumer 增量回调，为空时使用同步请求
     * @param streamingControl 本轮请求的取消信号
     * @return 完整的助手消息及调用统计
     * @throws RuntimeException 请求失败、任务取消或响应解析失败
     */
    AiInvocationResult<AgentAssistantMessage> chat(List<AgentMessageDO> messages,
                                                   NotebookSummary notebookSummary,
                                                   AgentSceneType sceneType,
                                                   String currentTitle,
                                                   String currentSummary,
                                                   String currentContent,
                                                   Consumer<String> chunkConsumer,
                                                   StreamingControl streamingControl);

    /**
     * 生成文章草稿（非流式）
     *
     * @param messages        历史消息列表
     * @param notebookSummary 当前笔记本摘要上下文
     * @return 生成的草稿结果
     */
    AiInvocationResult<ArticleDraftResult> generateDraft(List<AgentMessageDO> messages, NotebookSummary notebookSummary);

    /**
     * 生成文章草稿（流式）
     *
     * @param messages        历史消息列表
     * @param notebookSummary 当前笔记本摘要上下文
     * @param chunkConsumer   内容块回调Consumer，用于处理流式响应
     * @return 生成的草稿结果
     */
    default AiInvocationResult<ArticleDraftResult> generateDraft(List<AgentMessageDO> messages,
                                                                 NotebookSummary notebookSummary,
                                                                 Consumer<String> chunkConsumer) {
        return generateDraft(messages, notebookSummary, chunkConsumer, StreamingControl.noop());
    }

    /**
     * 根据会话材料和记事本生成初稿。
     *
     * @param messages 按时间排序的会话材料
     * @param notebookSummary 当前记事本摘要
     * @param chunkConsumer 增量回调，为空时使用同步请求
     * @param streamingControl 本轮请求的取消信号
     * @return 待调用方校验并保存的草稿结果及调用统计
     * @throws RuntimeException 请求失败、任务取消或响应解析失败
     */
    AiInvocationResult<ArticleDraftResult> generateDraft(List<AgentMessageDO> messages,
                                                         NotebookSummary notebookSummary,
                                                         Consumer<String> chunkConsumer,
                                                         StreamingControl streamingControl);

    /**
     * 优化现有文章草稿
     *
     * @param instruction     优化指令
     * @param currentTitle    当前标题
     * @param currentSummary  当前摘要
     * @param currentContent  当前正文内容
     * @return 优化后的草稿结果
     */
    AiInvocationResult<ArticleDraftResult> optimizeDraft(String instruction, String currentTitle, String currentSummary, String currentContent);

    /**
     * 从正文中提取文章摘要
     *
     * @param title   当前标题
     * @param content 当前正文内容
     * @return AI 提炼后的摘要
     */
    AiInvocationResult<ArticleSummaryResponse> extractSummary(String title, String content);

    /**
     * 对笔记本内容进行摘要
     *
     * @param messages        历史消息列表
     * @param currentNotebook 当前笔记本摘要
     * @return 更新后的笔记本摘要
     */
    AiInvocationResult<NotebookSummary> summarizeNotebook(List<AgentMessageDO> messages, NotebookSummary currentNotebook);
}
