package com.putl.agentservice.notebook;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 负责会话归属及首稿关联的持久化。
 */
@Service
public class WritingPlanService {

    private final AgentSessionMapper sessions;

    public WritingPlanService(AgentSessionMapper sessions) {
        this.sessions = sessions;
    }

    /**
     * 解析会话的持久化快照，兼容已有草稿但从未保存计划的会话。
     *
     * @param session 已完成访问校验的会话
     * @return 当前状态、版本和计划内容
     */
    public WritingNotebook snapshot(AgentSessionDO session) {
        NotebookMode mode = session.getNotebookMode();
        if (mode == null) {
            mode = session.getTargetDraftId() == null ? NotebookMode.CHAT : NotebookMode.WRITING;
        }
        int version = Objects.requireNonNullElse(session.getPlanVersion(), 0);
        String json = session.getWritingPlan();
        return new WritingNotebook(mode, version, json == null ? null : JsonUtil.parseObject(json, WritingPlan.class));
    }

    /**
     * 查找当前用户可访问的会话。
     *
     * @param sessionId 要访问的会话 ID
     * @param userId 来自认证上下文的用户 ID
     * @return 会话记录及其当前计划版本
     * @throws IllegalArgumentException 会话不存在、已删除或不属于当前用户
     */
    public AgentSessionDO requireOwnedSession(Integer sessionId, String userId) {
        return requireOwner(sessionId == null ? null : sessions.selectById(sessionId), userId);
    }

    /**
     * 验证首稿请求引用的已确认版本。
     *
     * @param session 已校验访问权限的会话
     * @param planVersion 本次首稿请求提交的版本
     * @return 可作为首稿输入的冻结计划
     * @throws IllegalArgumentException 会话仍在聊天或请求版本与已确认版本不同
     */
    public WritingPlan requireConfirmedPlan(AgentSessionDO session, Integer planVersion) {
        WritingNotebook notebook = snapshot(session);
        if (notebook.mode() != NotebookMode.WRITING || notebook.plan() == null
                || !Objects.equals(notebook.planVersion(), planVersion)) {
            throw new IllegalArgumentException("请提交已确认的计划版本");
        }
        return notebook.plan();
    }

    /**
     * 串行提交首稿关联。模型调用应在事务外完成；仅在提交过程中锁定会话。
     * 竞争请求发现首稿已关联时直接复用该草稿。远端写入异常交由调用方报告。
     *
     * @param sessionId 当前会话
     * @param userId 经认证的会话所有者
     * @param planVersion 生成时使用的已确认版本
     * @param createDraft 创建文章服务草稿的操作，仅在当前没有关联草稿时调用
     * @return 已关联草稿的标识及此次是否新建
     */
    @Transactional
    public DraftCommit commitFirstDraft(Integer sessionId, String userId, Integer planVersion,
                                                 Supplier<CreateDraftResponse> createDraft) {
        AgentSessionDO session = lockOwnedSession(sessionId, userId);
        requireConfirmedPlan(session, planVersion);
        return bindFirstDraft(session, createDraft);
    }

    /** 工具的首次落稿只提交稿件关联，生成素材保存在本次工具授权里。 */
    @Transactional
    public DraftCommit commitToolFirstDraft(Integer sessionId, String userId, Supplier<CreateDraftResponse> createDraft) {
        return bindFirstDraft(lockOwnedSession(sessionId, userId), createDraft);
    }

    private AgentSessionDO lockOwnedSession(Integer sessionId, String userId) {
        return requireOwner(sessions.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, sessionId).last("FOR UPDATE")), userId);
    }

    private DraftCommit bindFirstDraft(AgentSessionDO session, Supplier<CreateDraftResponse> createDraft) {
        if (session.getTargetDraftId() != null) {
            return new DraftCommit(session.getTargetDraftId(), null);
        }
        // 旧会话可能只保存了文章 ID。持锁后复查，避免并发生成把原文章换成新稿。
        if (session.getTargetArticleId() != null) {
            throw new IllegalArgumentException("当前会话已有文章，请在新会话中生成首稿");
        }
        CreateDraftResponse draft = createDraft.get();
        if (draft == null || draft.getArticleId() == null || draft.getArticleId() <= 0
                || draft.getDraftId() == null || draft.getDraftId() <= 0) {
            throw new IllegalStateException("首稿缺少有效的文章或工作稿标识");
        }
        int updated = sessions.updateById(AgentSessionDO.builder().id(session.getId()).targetDraftId(draft.getDraftId())
                .targetArticleId(draft.getArticleId()).notebookMode(NotebookMode.WRITING).build());
        if (updated != 1) throw new IllegalStateException("首稿关联失败，请重试");
        return new DraftCommit(draft.getDraftId(), draft);
    }

    /**
     * @param draftId 已关联的草稿 ID
     * @param created 此次创建的响应，复用已有草稿时为空
     */
    public record DraftCommit(Integer draftId, CreateDraftResponse created) {
    }

    private AgentSessionDO requireOwner(AgentSessionDO session, String userId) {
        if (session == null || userId == null || !userId.equals(String.valueOf(session.getUserId()))
                || session.getStatus() == AgentSessionStatus.DELETED) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
        return session;
    }
}
