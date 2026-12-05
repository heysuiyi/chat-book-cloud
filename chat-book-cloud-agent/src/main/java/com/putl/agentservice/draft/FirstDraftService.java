package com.putl.agentservice.draft;

import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.WritingPlan;

/**
 * 草稿生成服务接口
 * <p>提供基于AI的文章草稿生成功能，支持同步和WebSocket两种调用方式</p>
 *
 * @author ChatBook Cloud Team
 * @since 1.0.0
 */
public interface FirstDraftService {

    /**
     * 使用认证用户已确认的计划书版本同步生成首稿。
     * 重复提交同一版本可返回现有草稿。
     *
     * @param request 会话 ID 和已确认的计划版本
     * @return 已保存的草稿内容和来源计划版本
     * @throws IllegalArgumentException 会话不可访问、计划未确认或版本不匹配
     */
    DraftGenerateResponse generateDraft(GenerateDraftRequest request);

    /** 使用书稿服务已验证的章节素材同步生成。 */
    DraftGenerateResponse generateChapterDraft(GenerateDraftRequest request, WritingPlan chapterMaterial);

    /**
     * 通过 WebSocket 启动首稿生成。增量是预览，完成事件携带已保存的草稿。
     * 会话或版本校验失败时发送失败事件。
     *
     * @param userId WebSocket 认证用户 ID
     * @param request 会话 ID 和工具授权 ID
     */
    void generateDraftByWebSocket(String userId, GenerateDraftRequest request);

    /**
     * 请求停止当前连接用户的首稿生成。已经提交的草稿可以在会话详情中恢复。
     *
     * @param userId WebSocket 认证用户 ID
     * @param request 通过会话 ID 定位运行
     */
    void cancelDraftGenerationByWebSocket(String userId, GenerateDraftRequest request);
}
