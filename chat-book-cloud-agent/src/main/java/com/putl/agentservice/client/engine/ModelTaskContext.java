package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import java.util.concurrent.atomic.AtomicReference;

import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.model.vo.FirstDraftSection;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.ProjectReadTurn;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.DraftReviewReport.ReviewFocus;
import online.putl.harness.runtime.tool.Tool;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

/**
 * AI文章执行上下文
 * <p>封装AI任务执行所需的所有上下文信息，包括消息历史、笔记本摘要、场景类型等</p>
 *
 * @author ChatBook Cloud Team
 * @since 1.0.0
 */
@Getter
@Builder
public class ModelTaskContext {

    /**
     * 历史消息列表，包含用户和助手的对话记录
     */
    private final List<AgentMessageDO> messages;

    /**
     * 笔记本摘要信息，提供相关背景知识
     */
    private final NotebookSummary notebookSummary;

    /**
     * 指令内容，用于优化或特定任务
     */
    private final String instruction;

    /**
     * 当前文章标题
     */
    private final String currentTitle;

    /**
     * 当前文章摘要
     */
    private final String currentSummary;

    /**
     * 当前文章内容
     */
    private final String currentContent;

    /** 工作区在本轮选入的状态说明，以数据消息发送。 */
    @Builder.Default
    private final List<String> workspaceFacts = List.of();

    /** Harness 本轮实际选入的工作台工具。内部读稿使用独立回执协议。 */
    @Builder.Default
    private final List<Tool.Spec> workspaceTools = List.of();

    /** 缺省表示本轮尚未读取。不可用的读取也会产生观察。 */
    private final DraftReadObservation draftReadObservation;

    /** Runtime 生成的本轮模式和任务指令。 */
    private final String runtimeInstructions;

    /** 当前计划数据，首稿任务使用已确认快照。 */
    private final WritingPlan writingPlan;

    private final FirstDraftSection firstDraftSection;

    private final FirstDraftSection.Repair firstDraftSectionRepair;

    /** 复杂改写的原稿、候选及校验意见。 */
    private final DraftRewriteTurn draftEditTurn;

    private final ProjectReadTurn projectReadTurn;

    /** 项目候选生成或审稿使用的资料摘录快照。 */
    private final List<Evidence> reviewEvidence;

    /** 定点修复的复验范围，普通审稿时为空。 */
    private final ReviewFocus reviewFocus;

    private final boolean chapterDependencyReview;

    /** 作者允许提议标注的事实、口径与单位。 */
    private final List<Fact> factCatalogue;

    /** 本次聊天运行的厂商、模型和思考档位覆盖项，其他任务默认使用服务器配置。 */
    private final AgentModelSelection modelSelection;

    private final AtomicReference<ModelTarget> routeAffinity;
}
