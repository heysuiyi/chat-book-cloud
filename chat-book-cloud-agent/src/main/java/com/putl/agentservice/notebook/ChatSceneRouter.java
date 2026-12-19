package com.putl.agentservice.notebook;

import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/** 从已有写作状态派生工作台场景和草稿准备度。 */
@Component
public class ChatSceneRouter {

    public SceneDecision chatState(AgentSessionDO session, NotebookSummary notebook, boolean hasDraftContext) {
        AgentSceneType scene = resolveBaselineScene(session, notebook, hasDraftContext);
        return buildDecision(scene, scene, null, AgentAssistantAction.ASK, resolveDraftReadiness(notebook));
    }

    public SceneDecision finalizeDecision(SceneDecision currentDecision,
                                          NotebookSummary notebook,
                                          boolean hasDraftContext) {
        if (currentDecision == null) {
            currentDecision = chatState(null, notebook, hasDraftContext);
        }
        // 重新评估草稿准备度
        DraftReadiness readiness = resolveDraftReadiness(notebook);
        // 根据草稿上下文和当前场景确定下一场景
        AgentSceneType nextScene = hasDraftContext || currentDecision.getCurrentScene() == AgentSceneType.DRAFT
                ? AgentSceneType.EDIT
                : readiness == DraftReadiness.READY ? AgentSceneType.DRAFT : currentDecision.getCurrentScene();
        // 根据当前场景确定助手的下一步动作
        AgentAssistantAction action = switch (currentDecision.getCurrentScene()) {
            case LEARN -> AgentAssistantAction.TEACH;  // 学习场景：教学动作
            case EDIT -> AgentAssistantAction.EDIT_DRAFT;  // 编辑场景：编辑草稿动作
            case DRAFT -> hasDraftContext ? AgentAssistantAction.EDIT_DRAFT : AgentAssistantAction.GENERATE_DRAFT;  // 草稿场景：生成或编辑
            default -> nextScene == AgentSceneType.DRAFT ? AgentAssistantAction.SUGGEST_DRAFT : AgentAssistantAction.ASK;  // 默认：建议草稿或提问
        };
        return buildDecision(
                currentDecision.getCurrentScene(),
                nextScene,
                currentDecision.getSwitchReason(),
                action,
                readiness);
    }

    public NotebookSummary applyDecision(NotebookSummary notebook,
                                         SceneDecision decision,
                                         boolean hasDraftContext) {
        // 如果笔记本为空，创建空的笔记本摘要
        NotebookSummary source = notebook == null ? NotebookSummary.builder().build() : notebook;
        // 获取最终确定的决策结果
        SceneDecision effective = finalizeDecision(decision, source, hasDraftContext);
        // 构建更新后的笔记本摘要，保留原有内容并更新场景相关字段
        return NotebookSummary.builder()
                .goal(source.getGoal())
                .audience(source.getAudience())  // 保留写作目标
                .currentScene(effective.getCurrentScene())  // 更新当前场景
                .userIntent(source.getUserIntent())  // 保留用户意图
                .facts(defaultList(source.getFacts()))  // 保留事实列表
                .knowledgePoints(defaultList(source.getKnowledgePoints()))  // 保留知识点列表
                .openQuestions(defaultList(source.getOpenQuestions()))  // 保留待解决问题列表
                .outline(defaultList(source.getOutline()))  // 保留大纲列表
                .styleRules(defaultList(source.getStyleRules()))  // 保留风格规则列表
                .editingTargets(defaultList(source.getEditingTargets()))  // 保留编辑目标列表
                .draftReadiness(effective.getDraftReadiness())  // 更新草稿准备度
                .nextSuggestedAction(effective.getAssistantAction())  // 更新下一步建议动作
                .summary(source.getSummary())  // 保留摘要内容
                .build();
    }

    public SceneDecision draftGeneratedDecision(NotebookSummary notebook) {
        DraftReadiness readiness = resolveDraftReadiness(notebook);
        return buildDecision(
                AgentSceneType.DRAFT,
                AgentSceneType.EDIT,
                "首稿已经生成，下一阶段切换为智能编辑和补全。",
                AgentAssistantAction.EDIT_DRAFT,
                readiness == DraftReadiness.NOT_READY ? DraftReadiness.READY : readiness);
    }
    public DraftReadiness resolveDraftReadiness(NotebookSummary notebook) {
        if (notebook == null) {
            return DraftReadiness.NOT_READY;
        }
        // 基于启发式规则评估准备度
        DraftReadiness heuristic = heuristicReadiness(notebook);
        // 获取持久化的准备度状态
        DraftReadiness persisted = DraftReadiness.safeValue(notebook.getDraftReadiness());
        // 取两者中较高的准备度级别
        return heuristic.ordinal() > persisted.ordinal() ? heuristic : persisted;
    }

    private DraftReadiness heuristicReadiness(NotebookSummary notebook) {
        // 统计各类信息的数量
        int factCount = safeSize(notebook.getFacts());  // 事实数量
        int knowledgeCount = safeSize(notebook.getKnowledgePoints());  // 知识点数量
        int outlineCount = safeSize(notebook.getOutline());  // 大纲条目数量
        int openQuestionCount = safeSize(notebook.getOpenQuestions());  // 待解决问题数量
        // 判断是否有明确的写作目标或摘要
        boolean hasGoal = StringUtils.hasText(notebook.getGoal()) || StringUtils.hasText(notebook.getSummary());

        // 准备就绪条件：大纲至少2条，事实+知识点至少3个，待解决问题不超过1个
        if (outlineCount >= 2 && factCount + knowledgeCount >= 3 && openQuestionCount <= 1) {
            return DraftReadiness.READY;
        }
        // 部分准备条件：有明确目标或积累了部分信息
        if (hasGoal || factCount + knowledgeCount + outlineCount > 0) {
            return DraftReadiness.PARTIAL;
        }
        // 未准备：缺乏足够的信息支撑
        return DraftReadiness.NOT_READY;
    }

    private AgentSceneType resolveBaselineScene(AgentSessionDO session,
                                                NotebookSummary notebook,
                                                boolean hasDraftContext) {
        if (session != null && session.getTargetArticleId() != null) return AgentSceneType.EDIT;
        AgentSceneType notebookScene = notebook == null ? null : notebook.getCurrentScene();
        if (notebookScene != null) {
            return notebookScene.toRuntimeScene();
        }
        // 其次使用会话中的场景类型
        if (session != null && session.getSceneType() != null) {
            return session.getSceneType().toRuntimeScene();
        }
        // 默认场景：有草稿则为编辑，否则为讨论
        return hasDraftContext ? AgentSceneType.EDIT : AgentSceneType.DISCUSS;
    }

    private SceneDecision buildDecision(AgentSceneType currentScene,
                                        AgentSceneType nextScene,
                                        String switchReason,
                                        AgentAssistantAction assistantAction,
                                        DraftReadiness draftReadiness) {
        return SceneDecision.builder()
                .currentScene(currentScene == null ? AgentSceneType.DISCUSS : currentScene)  // 默认场景为讨论
                .nextScene(nextScene == null ? currentScene : nextScene)  // 下一场景默认为当前场景
                .switchReason(switchReason)  // 切换原因
                .assistantAction(assistantAction == null ? AgentAssistantAction.ASK : assistantAction)  // 默认动作为提问
                .draftReadiness(DraftReadiness.safeValue(draftReadiness))  // 安全的草稿准备度值
                .build();
    }

    private int safeSize(List<String> values) {
        return values == null ? 0 : values.size();
    }

    private List<String> defaultList(List<String> values) {
        return values == null ? List.of() : values;
    }
}
