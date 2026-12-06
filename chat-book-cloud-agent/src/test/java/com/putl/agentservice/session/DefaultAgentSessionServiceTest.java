package com.putl.agentservice.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.BranchAgentSessionRequest;
import com.putl.agentservice.model.vo.AgentSessionDetailResponse;
import com.putl.agentservice.model.vo.AgentSessionPageResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.NotebookInitializer;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultAgentSessionServiceTest {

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

    private DefaultAgentSessionService service;

    @BeforeEach
    void setUp() {
        AgentModelProperties properties = new AgentModelProperties();
        service = new DefaultAgentSessionService(
                agentSessionMapper,
                agentMessageMapper,
                notebookInitializer,
                notebookSummaryStore,
                properties,
                articleClient,
                new WritingPlanService(agentSessionMapper));
        UserContext.setUser(UserInfo.builder().userId("7").build());
    }

    @AfterEach
    void tearDown() {
        UserContext.remove();
    }

    @Test
    void branchCopiesOnlyPlainVisibleTextUpToTheSelectedAssistantAnswer() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), AgentMessageDO.class);
        var source = AgentSessionDO.builder().id(42).userId(7).title("原会话").targetDraftId(9).build();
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
            assertNull(branch.getTargetDraftId());
            assertNull(branch.getTargetArticleId());
            branch.setId(57);
            return 1;
        });

        assertEquals(57, service.branchSession(new BranchAgentSessionRequest(42, 12, "req")).getSessionId());
        verify(agentSessionMapper).insertBranch(57, 42, 12, 7, "req");
        var copied = org.mockito.ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, org.mockito.Mockito.times(2)).insert(copied.capture());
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
                .targetDraftId(12)
                .createTime(LocalDateTime.of(2026, 4, 10, 10, 0))
                .updateTime(LocalDateTime.of(2026, 4, 11, 8, 30))
                .build();
        Page<AgentSessionDO> page = new Page<>(1, 12, 1);
        page.setRecords(List.of(record));
        when(agentSessionMapper.selectPage(any(Page.class), any())).thenReturn(page);

        AgentSessionPageResponse response = service.getSessionPage(1, 12, "并发");

        assertEquals(1L, response.getTotal());
        assertEquals(1, response.getList().size());
        assertEquals(101, response.getList().get(0).getId());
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
    void getSessionDetailShouldNotReturnDraftFromAnotherAccount() {
        AgentSessionDO session = AgentSessionDO.builder().id(102).userId(7).targetDraftId(12).build();
        when(agentSessionMapper.selectOne(any())).thenReturn(session);
        when(notebookSummaryStore.getNotebook(102)).thenReturn(NotebookSummary.builder().build());
        when(agentMessageMapper.selectList(any())).thenReturn(List.of());
        when(articleClient.getDraftDetail(12)).thenReturn(CommonResult.success(
                DraftDetailDTO.builder().draftId(12).userId(8).content("另一位作者的草稿").build()));

        assertNull(service.getSessionDetail(102).getDraft());
    }

    @Test
    void deleteSessionShouldScopeTheUpdateToTheCurrentOwner() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), AgentSessionDO.class);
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
}
