package com.putl.agentservice.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.ConversationTurnMapper;
import com.putl.agentservice.mapper.PlanDocuments;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.BranchAgentSessionRequest;
import com.putl.agentservice.model.dto.CreateAgentSessionRequest;
import com.putl.agentservice.model.vo.AgentSessionDetailResponse;
import com.putl.agentservice.model.vo.AgentSessionPageResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WorkspaceContext;
import com.putl.agentservice.notebook.NotebookInitializer;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.PlanDocumentService.Document;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentSessionServiceTest {

    @Mock
    private AgentSessionMapper agentSessionMapper;

    @Mock
    private AgentMessageMapper agentMessageMapper;

    @Mock
    private NotebookInitializer notebookInitializer;

    @Mock
    private NotebookSummaryStore notebookSummaryStore;

    @Mock
    private ArticleClient articleClient;

    @Mock
    private PlanDocuments documents;

    @Mock
    private ConversationTurnMapper turns;

    @Mock
    private AgentWorkspaceService workspaces;

    private AgentSessionService service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), AgentSessionDO.class);
        service = new AgentSessionService(
                agentSessionMapper,
                agentMessageMapper,
                notebookInitializer,
                notebookSummaryStore,
                articleClient,
                new WritingPlanService(agentSessionMapper), documents, workspaces,
                new com.putl.agentservice.chat.ConversationTurns(agentSessionMapper, agentMessageMapper, turns,
                        org.mockito.Mockito.mock(com.putl.agentservice.tool.ToolApprovalService.class)));
        UserContext.setUser(UserInfo.builder().userId("7").build());
    }

    @AfterEach
    void tearDown() {
        UserContext.remove();
    }

    @Test
    void plainChatsNeverReadAnArticleAndTheSameArticleCanHaveIndependentConversations() {
        var rows = new java.util.ArrayList<AgentSessionDO>();
        when(agentSessionMapper.insert(any(AgentSessionDO.class))).thenAnswer(call -> {
            AgentSessionDO row = call.getArgument(0);
            rows.add(row);
            row.setId(rows.size());
            return 1;
        });
        var request = new CreateAgentSessionRequest();
        assertNull(service.createSession(request).getArticleId());
        assertEquals("", rows.get(0).getModel());
        assertEquals(NotebookMode.CHAT, rows.get(0).getNotebookMode());
        assertEquals(AgentSceneType.DISCUSS, rows.get(0).getSceneType());
        assertEquals(PromptTemplates.VERSION, rows.get(0).getPromptVersion());
        assertNull(rows.get(0).getTargetDraftId());
        verifyNoInteractions(articleClient);

        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        request.setArticleId(88);
        assertEquals(2, service.createSession(request).getSessionId());
        assertEquals(3, service.createSession(request).getSessionId());
        for (var row : rows.subList(1, 3)) {
            assertEquals(7, row.getUserId());
            assertEquals(88, row.getTargetArticleId());
            assertEquals(9, row.getTargetDraftId());
            assertEquals(AgentSceneType.EDIT, row.getSceneType());
            assertEquals(NotebookMode.WRITING, row.getNotebookMode());
        }
        verify(articleClient, times(2)).getWorkspaceArticle(7, 88);
    }

    @Test
    void recentChatsIncludeLegacyAndArticleConversationsWithoutAWorkspace() {
        when(agentSessionMapper.selectPage(any(Page.class), any())).thenAnswer(call -> {
            Page<AgentSessionDO> page = call.getArgument(0);
            assertEquals(1L, page.getCurrent());
            assertEquals(50L, page.getSize());
            LambdaQueryWrapper<AgentSessionDO> query = call.getArgument(1);
            String sql = query.getSqlSegment();
            assertTrue(sql.contains("workspace_id IS NULL"), sql);
            assertFalse(sql.contains("target_article_id") || sql.contains("target_draft_id"), sql);
            assertTrue(sql.contains("user_id =") && sql.contains("status <>"), sql);
            assertTrue(query.getParamNameValuePairs().values().containsAll(List.of(7, AgentSessionStatus.DELETED)));
            assertFalse(sql.contains("LIKE"), sql);
            return page;
        });
        assertEquals(0L, service.getSessionPage(-1, 500, " ", null, null).getTotal());
        assertThrows(IllegalArgumentException.class, () -> service.getSessionPage(1, 12, "", null, 0));
    }

    @Test
    void workspaceConversationHasNoArticleOrDraftUnlessExplicitlyChosen() {
        var request = new CreateAgentSessionRequest();
        request.setWorkspaceId(8);
        when(agentSessionMapper.insert(any(AgentSessionDO.class))).thenAnswer(call -> {
            AgentSessionDO row = call.getArgument(0);
            assertEquals(8, row.getWorkspaceId());
            assertNull(row.getTargetArticleId());
            assertNull(row.getTargetDraftId());
            assertEquals(NotebookMode.CHAT, row.getNotebookMode());
            row.setId(41);
            return 1;
        });
        assertEquals(8, service.createSession(request).getWorkspaceId());
        verify(workspaces).requireOwned(8);
        when(workspaces.requireOwned(9)).thenThrow(new IllegalArgumentException());
        request.setWorkspaceId(9);
        assertThrows(IllegalArgumentException.class, () -> service.createSession(request));
        assertThrows(IllegalArgumentException.class, () -> service.getSessionPage(1, 12, null, 9, null));
        verifyNoInteractions(articleClient, agentMessageMapper);
    }

    @ParameterizedTest
    @CsvSource({"8,88,DRAFT,3", "7,89,DRAFT,3", "7,88,DELETED,3", "7,88,UNKNOWN,3", "7,88,DRAFT,0"})
    void invalidOrForeignArticlesCannotCreateOrClaimChats(int owner, int articleId, String status, int version) {
        var invalid = article();
        invalid.setUserId(owner);
        invalid.setArticleId(articleId);
        invalid.setStatus(status);
        invalid.setCurrentVersionNo(version);
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(invalid));
        var request = new CreateAgentSessionRequest();
        request.setArticleId(88);

        assertThrows(IllegalArgumentException.class, () -> service.createSession(request));
        assertThrows(IllegalArgumentException.class, () -> service.context(null, 88));
        assertThrows(IllegalArgumentException.class, () -> service.bindArticle(42, 88));
        verifyNoInteractions(agentSessionMapper, turns);
    }

    @Test
    void legacyConversationPicksUpTheFirstVersionSavedInAnotherConversation() {
        var sibling = AgentSessionDO.builder().id(42).userId(7).targetArticleId(88).build();
        when(agentSessionMapper.selectOne(any())).thenReturn(sibling);
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        when(agentSessionMapper.completeWorkspaceBinding(42, 7, 88, 9)).thenReturn(1);
        assertTrue(toolIds(service.context(42, 88)).contains("read_article_draft"));
        assertEquals(9, sibling.getTargetDraftId());
        assertEquals(NotebookMode.WRITING, sibling.getNotebookMode());
    }

    @Test
    void legacyConversationCannotOverwriteAConflictingBinding() {
        when(agentSessionMapper.selectOne(any())).thenReturn(
                AgentSessionDO.builder().id(42).userId(7).targetArticleId(88).build());
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        when(agentSessionMapper.selectById(42)).thenReturn(
                AgentSessionDO.builder().id(42).userId(7).targetArticleId(88).targetDraftId(10).build());
        var context = service.context(42, 88);
        assertEquals("UNAVAILABLE", context.status());
        assertTrue(context.tools().isEmpty());
    }

    @Test
    void bindingLocksAnOwnedChatAndRepeatingTheSameTargetDoesNotWriteAgain() {
        var chat = AgentSessionDO.builder().id(42).userId(7).build();
        var bound = AgentSessionDO.builder().id(42).userId(7).targetArticleId(88).targetDraftId(9).build();
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        when(agentSessionMapper.selectOne(any())).thenReturn(chat, bound);
        when(agentSessionMapper.updateById(any(AgentSessionDO.class))).thenReturn(1);

        var result = service.bindArticle(42, 88);
        assertEquals(88, result.articleId());
        assertEquals(result, service.bindArticle(42, 88));
        verify(turns).countConflictingTurns(42);
        var changed = ArgumentCaptor.forClass(AgentSessionDO.class);
        verify(agentSessionMapper).updateById(changed.capture());
        assertEquals(42, changed.getValue().getId());
        assertEquals(88, changed.getValue().getTargetArticleId());
        assertEquals(9, changed.getValue().getTargetDraftId());
        assertEquals(NotebookMode.WRITING, changed.getValue().getNotebookMode());
        verify(agentSessionMapper, times(2)).selectOne(argThat(wrapper -> {
            var query = (LambdaQueryWrapper<?>) wrapper;
            return query.getSqlSegment().contains("FOR UPDATE")
                    && query.getParamNameValuePairs().values().containsAll(List.of(42, 7, AgentSessionStatus.DELETED));
        }));
    }

    @Test
    void cannotRetargetAChatDuringAReplyOrReplaceEitherPartOfAnExistingBinding() {
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        when(agentSessionMapper.selectOne(any())).thenReturn(
                AgentSessionDO.builder().id(42).userId(7).build(),
                AgentSessionDO.builder().id(42).userId(7).targetArticleId(99).build(),
                AgentSessionDO.builder().id(42).userId(7).targetArticleId(88).targetDraftId(10).build());
        when(turns.countConflictingTurns(42)).thenReturn(1);
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(IllegalArgumentException.class, () -> service.bindArticle(42, 88));
        }
        verify(turns).countConflictingTurns(42);
        verify(agentSessionMapper, never()).updateById(any(AgentSessionDO.class));
    }

    @Test
    void toolsFollowArticleStatusWhilePlansBelongOnlyToTheRequestedConversation() {
        var chat = service.context(null, null);
        assertEquals("UNBOUND", chat.status());
        assertTrue(toolIds(chat).containsAll(List.of("save_writing_plan", "start_article_draft")));
        assertFalse(toolIds(chat).contains("read_article_draft"));
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        var preview = service.context(null, 88);
        assertNull(preview.plan());
        assertEquals(3, preview.versionNo());
        assertTrue(toolIds(preview).containsAll(List.of("open_draft_editor", "read_article_draft", "precise_edit_draft")));
        assertFalse(toolIds(preview).contains("start_article_draft"));
        verifyNoInteractions(documents);

        when(agentSessionMapper.selectOne(any())).thenReturn(
                AgentSessionDO.builder().id(42).userId(7).targetArticleId(88).targetDraftId(9).build());
        var plan = new Document(2, "# 当前对话的计划");
        when(documents.current(42)).thenReturn(plan);
        assertThrows(IllegalArgumentException.class, () -> service.context(42, 99));
        var workspace = service.context(42, 88);
        assertEquals(plan, workspace.plan());
        assertTrue(toolIds(workspace).contains("read_writing_plan"));
        assertFalse(toolIds(workspace).contains("update_writing_plan"));
        when(notebookSummaryStore.getNotebook(42)).thenReturn(NotebookSummary.builder().build());
        var detail = service.getSessionDetail(42);
        assertEquals(workspace, detail.getWorkspace());
        assertEquals("文章正文", detail.getDraft().content());
        assertEquals(88, detail.getSession().getArticleId());
    }

    private List<String> toolIds(WorkspaceContext workspace) {
        return workspace.tools().stream().map(WorkspaceContext.Tool::id).toList();
    }

    @Test
    void branchCopiesOnlyPlainVisibleTextUpToTheSelectedAssistantAnswer() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), AgentMessageDO.class);
        var source = AgentSessionDO.builder().id(42).userId(7).title("原会话").workspaceId(8).targetArticleId(88).targetDraftId(9).build();
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(article()));
        when(agentSessionMapper.selectOne(any())).thenReturn(source);
        var anchor = AgentMessageDO.builder().id(12).sessionId(42).role(AgentMessageRole.ASSISTANT)
                .messageType("text").content("原回答").payload("{\"activity\":{}}").build();
        when(agentMessageMapper.selectById(12)).thenReturn(anchor);
        when(agentMessageMapper.selectList(any())).thenAnswer(call -> {
            var query = (com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<?>) call.getArgument(0);
            assertTrue(query.getSqlSegment().contains("id <="));
            assertTrue(query.getParamNameValuePairs().containsValue(12));
            return List.of(
                    AgentMessageDO.builder().id(10).role(AgentMessageRole.USER).messageType("text").content("原问题").build(),
                    AgentMessageDO.builder().id(11).role(AgentMessageRole.ASSISTANT).messageType("tool_approval")
                            .content("编辑操作").payload("{\"approvalId\":\"old\"}").build(),
                    anchor);
        });
        when(agentSessionMapper.insert(any(AgentSessionDO.class))).thenAnswer(call -> {
            AgentSessionDO branch = call.getArgument(0);
            assertEquals(9, branch.getTargetDraftId());
            assertEquals(8, branch.getWorkspaceId());
            assertEquals(88, branch.getTargetArticleId());
            assertEquals(NotebookMode.WRITING, branch.getNotebookMode());
            branch.setId(57);
            return 1;
        });

        when(turns.createHistory(org.mockito.ArgumentMatchers.eq(57), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(1);
        var response = service.branchSession(new BranchAgentSessionRequest(42, 12, "req"));
        assertEquals(57, response.getSessionId());
        assertEquals(8, response.getWorkspaceId());
        assertEquals(88, response.getArticleId());
        verify(agentSessionMapper).insertBranch(57, 42, 12, 7, "req");
        var copied = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(copied.capture());
        assertEquals(List.of("原问题", "原回答"), copied.getAllValues().stream().map(AgentMessageDO::getContent).toList());
        assertTrue(copied.getAllValues().stream().allMatch(msg -> msg.getSessionId().equals(57) && msg.getPayload() == null));
        verifyNoInteractions(notebookSummaryStore);
    }

    @Test
    void branchRequestRetryReturnsTheExistingBranchAndRejectsADifferentAnchor() {
        when(agentSessionMapper.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).userId(7).build());
        when(agentSessionMapper.findBranchRequest(7, "req"))
                .thenReturn(new AgentSessionMapper.BranchRecord(57, 42, 12));

        assertEquals(57, service.branchSession(new BranchAgentSessionRequest(42, 12, "req")).getSessionId());
        assertThrows(IllegalArgumentException.class, () -> service.branchSession(new BranchAgentSessionRequest(42, 15, "req")));
        verify(agentSessionMapper, never()).insert(any(AgentSessionDO.class));
        verifyNoInteractions(agentMessageMapper);
    }

    @Test
    void branchRejectsAnAnchorFromAnotherConversation() {
        when(agentSessionMapper.selectOne(any())).thenReturn(AgentSessionDO.builder().id(42).userId(7).build());
        when(agentMessageMapper.selectById(12)).thenReturn(AgentMessageDO.builder().id(12).sessionId(77)
                .role(AgentMessageRole.ASSISTANT).messageType("text").content("另一会话的答复").build());

        assertThrows(IllegalArgumentException.class, () -> service.branchSession(new BranchAgentSessionRequest(42, 12, "req")));
        verify(agentSessionMapper, never()).insert(any(AgentSessionDO.class));
    }

    @Test
    void getSessionPageShouldReturnMappedPageData() {
        AgentSessionDO record = AgentSessionDO.builder()
                .id(101)
                .title("Java 并发写作")
                .sceneType(AgentSceneType.LEARN)
                .status(AgentSessionStatus.ACTIVE)
                .targetArticleId(88)
                .targetDraftId(9)
                .createTime(LocalDateTime.of(2026, 4, 10, 10, 0))
                .updateTime(LocalDateTime.of(2026, 4, 11, 8, 30))
                .build();
        Page<AgentSessionDO> page = new Page<>(1, 12, 1);
        page.setRecords(List.of(record));
        when(agentSessionMapper.selectPage(any(Page.class), any())).thenAnswer(call -> {
            LambdaQueryWrapper<AgentSessionDO> query = call.getArgument(1);
            String sql = query.getSqlSegment();
            assertTrue(sql.contains("user_id =") && sql.contains("status <>") && sql.contains("target_article_id ="), sql);
            assertFalse(sql.contains("IS NULL"), sql);
            assertTrue(query.getParamNameValuePairs().values()
                    .containsAll(List.of(7, AgentSessionStatus.DELETED, 88, "%并发%")));
            return page;
        });

        AgentSessionPageResponse response = service.getSessionPage(1, 12, " 并发 ", null, 88);

        assertEquals(1L, response.getTotal());
        assertEquals(1, response.getList().size());
        assertEquals(101, response.getList().get(0).getId());
        assertEquals(88, response.getList().get(0).getArticleId());
        assertEquals("Java 并发写作", response.getList().get(0).getTitle());
        assertEquals(AgentSceneType.LEARN, response.getList().get(0).getSceneType());
    }

    @Test
    void getSessionDetailShouldRejectForeignSession() {
        when(agentSessionMapper.selectOne(any())).thenReturn(null);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.getSessionDetail(999));

        assertEquals("会话不存在或无权限访问", exception.getMessage());
    }

    @Test
    void getSessionDetailShouldReturnOnlyPublicSessionAndMessageFields() {
        AgentSessionDO session = AgentSessionDO.builder()
                .id(102)
                .userId(7)
                .title("系统设计复盘")
                .sceneType(AgentSceneType.DISCUSS)
                .notebookSummary("内部摘要")
                .promptVersion("v1")
                .status(AgentSessionStatus.ACTIVE)
                .build();
        NotebookSummary notebook = NotebookSummary.builder()
                .currentScene(AgentSceneType.LEARN)
                .build();
        when(agentSessionMapper.selectOne(any())).thenReturn(session);
        when(notebookSummaryStore.getNotebook(anyInt())).thenReturn(notebook);
        when(agentMessageMapper.selectList(any())).thenReturn(List.of(
                AgentMessageDO.builder().role(AgentMessageRole.USER).messageType("text").content("帮我写提纲")
                        .tokenInput(200).build(),
                AgentMessageDO.builder().role(AgentMessageRole.SYSTEM).messageType("tool_result")
                        .content("内部工具结果").build(),
                AgentMessageDO.builder().role(AgentMessageRole.ASSISTANT).messageType("text").content("可以")
                        .payload("{\"directReply\":true,\"internalPrompt\":\"系统提示词\"}").build()));

        AgentSessionDetailResponse response = service.getSessionDetail(102);

        assertEquals(102, response.getSession().getId());
        assertEquals("系统设计复盘", response.getSession().getTitle());
        assertEquals(AgentSceneType.LEARN, response.getSession().getSceneType());
        assertEquals(2, response.getMessages().size());
        var json = JsonUtil.getObjectMapper().valueToTree(response);
        assertFalse(json.has("notebook"));
        assertFalse(json.path("session").has("notebookSummary"));
        assertFalse(json.path("session").has("promptVersion"));
        assertFalse(json.path("session").has("userId"));
        assertFalse(json.path("messages").path(0).has("tokenInput"));
        assertTrue(json.path("messages").path(1).path("payload").path("directReply").asBoolean());
        assertFalse(json.path("messages").path(1).path("payload").has("internalPrompt"));
    }

    @Test
    void recoveryMatchesOnlyTheRequestedTurnAndDoesNotExposePrivateIds() {
        when(agentSessionMapper.selectOne(any())).thenReturn(AgentSessionDO.builder().id(102).userId(7).build());
        when(notebookSummaryStore.getNotebook(102)).thenReturn(NotebookSummary.builder().build());
        when(agentMessageMapper.selectList(any())).thenReturn(List.of(
                AgentMessageDO.builder().id(21).role(AgentMessageRole.USER).content("hi")
                        .payload("{\"requestId\":\"first\"}").build(),
                AgentMessageDO.builder().id(22).role(AgentMessageRole.ASSISTANT).content("你好")
                        .payload("{\"directReply\":true,\"requestId\":\"first\"}").build(),
                AgentMessageDO.builder().id(23).role(AgentMessageRole.USER).content("hi")
                        .payload("{\"requestId\":\"second\"}").build()));
        var completed = service.getSessionDetail(102, "first");
        assertEquals(22, completed.getRecoveredMessageId());
        assertEquals(23, service.getSessionDetail(102, "second").getRecoveredMessageId());
        assertNull(service.getSessionDetail(102, "different").getRecoveredMessageId());
        assertNull(service.getSessionDetail(102).getRecoveredMessageId());
        assertFalse(JsonUtil.toJsonString(completed).contains("requestId"));
    }

    @Test
    void getSessionDetailShouldNotReturnDraftFromAnotherAccount() {
        AgentSessionDO session = AgentSessionDO.builder().id(102).userId(7).targetArticleId(88).targetDraftId(9).build();
        when(agentSessionMapper.selectOne(any())).thenReturn(session);
        when(notebookSummaryStore.getNotebook(102)).thenReturn(NotebookSummary.builder().build());
        when(agentMessageMapper.selectList(any())).thenReturn(List.of());
        var foreign = article();
        foreign.setUserId(8);
        when(articleClient.getWorkspaceArticle(7, 88)).thenReturn(CommonResult.success(foreign));

        var detail = service.getSessionDetail(102);
        assertNull(detail.getDraft());
        assertEquals("UNAVAILABLE", detail.getWorkspace().status());
        assertTrue(detail.getWorkspace().tools().isEmpty());
    }

    @Test
    void deleteSessionShouldScopeTheUpdateToTheCurrentOwner() {
        when(agentSessionMapper.update(any(AgentSessionDO.class), any())).thenReturn(1);

        service.deleteSession(102);

        verify(agentSessionMapper).update(argThat(session -> session.getStatus() == AgentSessionStatus.DELETED),
                argThat(wrapper -> {
                    LambdaUpdateWrapper<AgentSessionDO> update = (LambdaUpdateWrapper<AgentSessionDO>) wrapper;
                    String sql = update.getSqlSegment();
                    return sql.contains("user_id") && sql.contains("status")
                            && update.getParamNameValuePairs().containsValue(7)
                            && update.getParamNameValuePairs().containsValue(102);
                }));
    }

    @Test
    void deleteSessionShouldAcceptRetriesButRejectUnknownSessions() {
        when(agentSessionMapper.exists(any())).thenReturn(true, false);

        service.deleteSession(102);

        assertThrows(IllegalArgumentException.class, () -> service.deleteSession(999));
    }

    private DraftDetailDTO article() {
        return DraftDetailDTO.builder().articleId(88).draftId(9).currentVersionNo(3)
                .userId(7).title("原文").status("DRAFT").content("文章正文").build();
    }
}
