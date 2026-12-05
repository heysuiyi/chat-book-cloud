package com.putl.agentservice.notebook;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.ConfirmWritingPlanRequest;
import com.putl.agentservice.model.dto.UpdateWritingPlanRequest;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 记事本计划的持久化边界。聊天阶段允许按版本编辑，确认时冻结当前版本。
 * 自动整理和手工编辑共用版本比较，后台结果只能更新它实际读取过的版本。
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
     * 保存手工编辑，要求聊天状态和当前版本匹配。内容相同的提交复用当前版本。
     *
     * @param request 用户读取的基准版本和编辑后的完整计划
     * @param userId 当前认证用户
     * @return 保存后的计划快照
     * @throws IllegalArgumentException 会话不可访问、状态已变化或版本冲突
     */
    public WritingNotebook save(UpdateWritingPlanRequest request, String userId) {
        AgentSessionDO session = requireOwnedSession(request.sessionId(), userId);
        WritingNotebook current = snapshot(session);
        if (current.mode() != NotebookMode.CHAT || !Objects.equals(current.planVersion(), request.planVersion())
                || request.plan() == null) {
            throw new IllegalArgumentException("计划版本已变化或已确认，请刷新后重试");
        }
        if (Objects.equals(current.plan(), request.plan())) {
            return current;
        }
        if (!writePlan(session, current.planVersion(), request.plan())) {
            throw new IllegalArgumentException("计划版本已变化，请刷新后重试");
        }
        return new WritingNotebook(NotebookMode.CHAT, current.planVersion() + 1, request.plan());
    }

    /**
     * 尝试保存聊天生成的计划。并发编辑或确认优先，发生冲突时返回最新快照。
     *
     * @param session 本轮开始时读取的会话，其中的版本用于比较
     * @param plan 聊天模型根据会话生成的候选内容
     * @return 当前持久化快照
     */
    public WritingNotebook propose(AgentSessionDO session, WritingPlan plan) {
        WritingNotebook current = snapshot(session);
        if (current.mode() == NotebookMode.CHAT && !Objects.equals(current.plan(), plan)
                && writePlan(session, current.planVersion(), plan)) {
            return new WritingNotebook(NotebookMode.CHAT, current.planVersion() + 1, plan);
        }
        return snapshot(requireOwnedSession(session.getId(), String.valueOf(session.getUserId())));
    }

    /**
     * 确认一个已有主题的计划版本。重复确认同一版本返回已确认状态。
     *
     * @param request 用户明确确认的计划版本
     * @param userId 当前认证用户
     * @return 已进入写作的冻结快照
     * @throws IllegalArgumentException 会话不可访问、版本冲突或计划缺少写作目标
     */
    public WritingNotebook confirm(ConfirmWritingPlanRequest request, String userId) {
        AgentSessionDO session = requireOwnedSession(request.sessionId(), userId);
        WritingNotebook current = snapshot(session);
        if (!Objects.equals(current.planVersion(), request.planVersion())) {
            throw new IllegalArgumentException("计划版本已变化，请刷新后重试");
        }
        if (current.plan() == null || current.plan().goal().isBlank()) {
            throw new IllegalArgumentException("请先保存当前计划并填写写作目标");
        }
        if (current.mode() == NotebookMode.WRITING) {
            return current;
        }
        int changed = sessions.update(null, Wrappers.<AgentSessionDO>lambdaUpdate()
                .eq(AgentSessionDO::getId, session.getId())
                .eq(AgentSessionDO::getNotebookMode, NotebookMode.CHAT)
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .eq(AgentSessionDO::getPlanVersion, current.planVersion())
                .set(AgentSessionDO::getNotebookMode, NotebookMode.WRITING));
        if (changed == 0) {
            WritingNotebook latest = snapshot(requireOwnedSession(session.getId(), userId));
            if (latest.mode() != NotebookMode.WRITING || latest.planVersion() != current.planVersion()) {
                throw new IllegalArgumentException("计划版本已变化，请刷新后重试");
            }
        }
        return new WritingNotebook(NotebookMode.WRITING, current.planVersion(), current.plan());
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

    /** 原子保存并确认作者已看过的工具计划。重复提交同一计划可以恢复编辑器跳转。 */
    public int freezeApprovedDraftPlan(String userId, Integer sessionId, int baseVersion, WritingPlan plan) {
        AgentSessionDO session = requireOwnedSession(sessionId, userId);
        WritingNotebook current = snapshot(session);
        int approvedVersion = baseVersion + 1;
        if (current.mode() == NotebookMode.WRITING && current.planVersion() == approvedVersion
                && Objects.equals(current.plan(), plan)) {
            return approvedVersion;
        }
        if (plan == null || plan.goal().isBlank() || plan.outline().isEmpty() || session.getTargetDraftId() != null
                || current.planVersion() != baseVersion) {
            throw new IllegalArgumentException("写作计划已经变化，请重新发起创作");
        }
        int changed = sessions.update(null, Wrappers.<AgentSessionDO>lambdaUpdate()
                .eq(AgentSessionDO::getId, sessionId)
                .eq(AgentSessionDO::getNotebookMode, current.mode())
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .isNull(AgentSessionDO::getTargetDraftId)
                .eq(AgentSessionDO::getPlanVersion, baseVersion)
                .set(AgentSessionDO::getWritingPlan, JsonUtil.toJsonString(plan))
                .set(AgentSessionDO::getPlanVersion, approvedVersion)
                .set(AgentSessionDO::getNotebookMode, NotebookMode.WRITING));
        if (changed == 0 && !Objects.equals(plan, requireConfirmedPlan(requireOwnedSession(sessionId, userId), approvedVersion))) {
            throw new IllegalArgumentException("写作计划已经变化，请重新发起创作");
        }
        return approvedVersion;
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
        AgentSessionDO session = requireOwner(sessions.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, sessionId).last("FOR UPDATE")), userId);
        requireConfirmedPlan(session, planVersion);
        if (session.getTargetDraftId() != null) {
            return new DraftCommit(session.getTargetDraftId(), null);
        }
        CreateDraftResponse draft = createDraft.get();
        sessions.updateById(AgentSessionDO.builder().id(sessionId).targetDraftId(draft.getDraftId()).build());
        return new DraftCommit(draft.getDraftId(), draft);
    }

    /**
     * @param draftId 已关联的草稿 ID
     * @param created 此次创建的响应，复用已有草稿时为空
     */
    public record DraftCommit(Integer draftId, CreateDraftResponse created) {
    }

    private boolean writePlan(AgentSessionDO session, int version, WritingPlan plan) {
        return sessions.update(null, Wrappers.<AgentSessionDO>lambdaUpdate()
                .eq(AgentSessionDO::getId, session.getId())
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .eq(AgentSessionDO::getNotebookMode, NotebookMode.CHAT)
                .eq(AgentSessionDO::getPlanVersion, version)
                .set(AgentSessionDO::getWritingPlan, JsonUtil.toJsonString(plan))
                .set(AgentSessionDO::getPlanVersion, version + 1)) == 1;
    }

    private AgentSessionDO requireOwner(AgentSessionDO session, String userId) {
        if (session == null || userId == null || !userId.equals(String.valueOf(session.getUserId()))
                || session.getStatus() == AgentSessionStatus.DELETED) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
        return session;
    }
}
