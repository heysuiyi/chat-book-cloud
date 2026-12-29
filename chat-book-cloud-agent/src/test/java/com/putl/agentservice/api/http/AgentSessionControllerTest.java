package com.putl.agentservice.api.http;

import com.putl.agentservice.api.ChatDelivery;
import com.putl.agentservice.chat.ConversationTurns;
import com.putl.agentservice.model.dto.CreateAgentSessionRequest;
import com.putl.agentservice.model.vo.AgentSessionCreateResponse;
import com.putl.agentservice.model.vo.AgentSessionPageResponse;
import com.putl.agentservice.model.vo.WorkspaceContext;
import com.putl.agentservice.notebook.PlanDocumentService.Document;
import com.putl.agentservice.session.AgentSessionService;
import com.putl.agentservice.mapper.AgentWorkspaceMapper.Workspace;
import com.putl.agentservice.session.AgentWorkspaceService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AgentSessionControllerTest {
    private final AgentSessionService sessions = mock(AgentSessionService.class);
    private final AgentWorkspaceService workspaces = mock(AgentWorkspaceService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AgentWorkspaceController(workspaces), new AgentSessionController(sessions, mock(ChatDelivery.class), mock(ConversationTurns.class))).build();

    @Test
    void listsWorkspacesAndMovesChatsWithoutAnArticle() throws Exception {
        var page = new AgentWorkspaceService.WorkspacePage(List.of(new Workspace(8, "专题")), 1);
        when(workspaces.page(1, 12, "专题")).thenReturn(page);
        when(sessions.getSessionPage(1, 12, null, null, null)).thenReturn(AgentSessionPageResponse.empty());
        when(sessions.getSessionPage(2, 8, "标题", 8, null)).thenReturn(AgentSessionPageResponse.empty());

        mvc.perform(get("/agent/session/workspaces").param("keyword", "专题"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.list[0].id").value(8))
                .andExpect(jsonPath("$.data.list[0].articleId").doesNotExist());
        mvc.perform(get("/agent/session/page"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/agent/session/page").param("pageNo", "2").param("pageSize", "8")
                        .param("keyword", "标题").param("workspaceId", "8"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
        verify(sessions).getSessionPage(2, 8, "标题", 8, null);
        mvc.perform(post("/agent/session/move").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":42,\"workspaceId\":8}")).andExpect(status().isOk());
        verify(workspaces).move(42, 8);
    }

    @Test
    void createsChatsWithAnOptionalArticleAndBindsOnlyOnExplicitRequest() throws Exception {
        var creation = new CreateAgentSessionRequest();
        creation.setArticleId(88);
        when(sessions.createSession(new CreateAgentSessionRequest()))
                .thenReturn(AgentSessionCreateResponse.builder().sessionId(41).build());
        when(sessions.createSession(creation))
                .thenReturn(AgentSessionCreateResponse.builder().sessionId(42).articleId(88).build());
        when(sessions.bindArticle(41, 88)).thenReturn(workspace());

        mvc.perform(post("/agent/session/create").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sessionId").value(41))
                .andExpect(jsonPath("$.data.articleId").doesNotExist());
        mvc.perform(post("/agent/session/create").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"articleId\":88}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sessionId").value(42))
                .andExpect(jsonPath("$.data.articleId").value(88));
        mvc.perform(post("/agent/session/bind").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":41,\"articleId\":88}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.articleId").value(88));
        verify(sessions).bindArticle(41, 88);
    }

    @Test
    void returnsTheSelectedConversationsPlanVersionAndToolCatalogue() throws Exception {
        when(sessions.context(null, null)).thenReturn(WorkspaceContext.of(null, null, null));
        when(sessions.context(42, 88)).thenReturn(workspace());
        mvc.perform(get("/agent/session/context"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("UNBOUND"));
        mvc.perform(get("/agent/session/context").param("articleId", "88").param("sessionId", "42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(3))
                .andExpect(jsonPath("$.data.plan.markdown").value("# 计划"))
                .andExpect(jsonPath("$.data.tools[0].id").value("open_draft_editor"))
                .andExpect(jsonPath("$.data.tools[0].title").value("在画布中打开文章"));
    }

    private WorkspaceContext workspace() {
        return new WorkspaceContext(88, "原文", "DRAFT", 3, new Document(2, "# 计划"),
                List.of(new WorkspaceContext.Tool("open_draft_editor", "在画布中打开文章")));
    }
}
