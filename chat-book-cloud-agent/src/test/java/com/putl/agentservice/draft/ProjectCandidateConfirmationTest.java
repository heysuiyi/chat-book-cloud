package com.putl.agentservice.draft;

import com.putl.agentservice.api.http.ProjectArticleCandidateController;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.harness.ProjectReadLoop;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectCandidateConfirmationTest {

    private final ProjectArticleCandidate candidate = mock(ProjectArticleCandidate.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ProjectCandidateConfirmation confirmation = new ProjectCandidateConfirmation(candidate, plans, articles, redis);
    private final DraftDetailDTO base = DraftDetailDTO.builder().draftId(21).userId(7).currentVersionNo(4).build();
    private final Map<String, String> pending = new HashMap<>();
    private final ProjectArticleCandidate.Request project = new ProjectArticleCandidate.Request("demo", List.of(),
            new WritingPlan("改写笔记", null, null, null, null, null));
    private final ProjectCandidateConfirmation.PrepareRequest prepare =
            new ProjectCandidateConfirmation.PrepareRequest(11, 21, 4, project);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        UserContext.setUser(UserInfo.builder().userId("7").build());
        var session = AgentSessionDO.builder().id(11).userId(7).targetDraftId(21).build();
        when(plans.requireOwnedSession(11, "7")).thenReturn(session);
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(21)).thenReturn(CommonResult.success(base));
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        doAnswer(call -> {
            assertEquals(Duration.ofMinutes(30), call.getArgument(2));
            pending.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), any(Duration.class));
        when(values.get(anyString())).thenAnswer(call -> pending.get(call.<String>getArgument(0)));
        when(candidate.preview(project)).thenReturn(preview());
    }

    @AfterEach
    void clearUser() {
        UserContext.remove();
    }

    @Test
    void preparesWithoutWritingAndConfirmsTheSameCandidateWithOneKey() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ProjectArticleCandidateController(candidate, confirmation)).build();
        var payload = mvc.perform(post("/agent/draft/project/candidate/prepare").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(prepare)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.preview.candidate.content").value("原样保存"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonUtil.getObjectMapper().readTree(payload).path("data").path("confirmationId").asText();
        verify(articles, never()).createDraftVersion(any());
        when(articles.createDraftVersion(any())).thenReturn(CommonResult.success(
                CreateDraftResponse.builder().draftId(21).versionNo(5).build()));
        var request = new ProjectCandidateConfirmation.ConfirmRequest(11, id);
        mvc.perform(post("/agent/draft/project/candidate/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidateVersionNo").value(5));
        assertEquals(5, confirmation.confirm(request).candidateVersionNo());
        var writes = ArgumentCaptor.forClass(CreateDraftVersionRequest.class);
        verify(articles, times(2)).createDraftVersion(writes.capture());
        assertEquals(writes.getAllValues().get(0), writes.getAllValues().get(1));
        assertEquals(id, writes.getValue().getConfirmationId());
        assertEquals("原样保存", writes.getValue().getContent());
        assertEquals(7, writes.getValue().getUserId());
        assertEquals("项目证据 SHA-256 fingerprint", writes.getValue().getInstruction());
    }

    @Test
    void confirmationRejectsAnotherArticleEvenWhenTheDraftAndAuthorMatch() {
        var session = AgentSessionDO.builder().id(11).userId(7).targetArticleId(42).targetDraftId(21).build();
        when(plans.requireOwnedSession(11, "7")).thenReturn(session);
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        base.setArticleId(42);
        var id = confirmation.prepare(prepare).confirmationId();
        base.setArticleId(43);

        assertThrows(IllegalArgumentException.class,
                () -> confirmation.confirm(new ProjectCandidateConfirmation.ConfirmRequest(11, id)));
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void rejectsAnExistingConfirmationInAnotherSessionOrAccount() {
        String id = confirmation.prepare(prepare).confirmationId();
        assertThrows(IllegalArgumentException.class,
                () -> confirmation.confirm(new ProjectCandidateConfirmation.ConfirmRequest(12, id)));
        UserContext.setUser(UserInfo.builder().userId("8").build());
        assertThrows(IllegalArgumentException.class,
                () -> confirmation.confirm(new ProjectCandidateConfirmation.ConfirmRequest(11, id)));
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void doesNotPrepareWhenTheBaseVersionChangesDuringPreview() {
        when(candidate.preview(project)).thenAnswer(call -> {
            base.setCurrentVersionNo(5);
            return preview();
        });
        assertThrows(IllegalArgumentException.class, () -> confirmation.prepare(prepare));
        assertEquals(0, pending.size());
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void incompletePreviewCannotBeConfirmed() {
        when(candidate.preview(project)).thenReturn(new ProjectArticleCandidate.Result(
                new ProjectReadLoop.Result(ProjectReadLoop.Status.INSUFFICIENT, List.of()), List.of(), null, null,
                new ProjectArticleCandidate.Timings(1, null, null)));
        assertNull(confirmation.prepare(prepare).confirmationId());
        assertEquals(0, pending.size());
    }

    private ProjectArticleCandidate.Result preview() {
        return new ProjectArticleCandidate.Result(new ProjectReadLoop.Result(ProjectReadLoop.Status.COMPLETE, List.of()),
                List.of(), new ArticleDraftResult("标题", null, "原样保存"),
                new DraftReviewReport(null, null, "review-v1", "fingerprint", List.of()),
                new ProjectArticleCandidate.Timings(1, 2L, 3L));
    }
}
