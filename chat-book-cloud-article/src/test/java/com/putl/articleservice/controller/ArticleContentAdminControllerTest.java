package com.putl.articleservice.controller;

import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.ArticleModerationService;
import com.putl.articleservice.utils.PageResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ArticleContentAdminControllerTest {

    private final ArticleModerationService moderation = mock(ArticleModerationService.class);
    private final ArticlePageService pages = mock(ArticlePageService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new ArticleContentAdminController(pages, moderation))
            .build();

    @Test
    void articleIdFilterReachesThePageServiceAlongsideStatus() throws Exception {
        when(pages.getAdminFullPage(argThat(filter -> Integer.valueOf(42).equals(filter.getArticleId())
                && Integer.valueOf(1).equals(filter.getStatus())))).thenReturn(PageResult.empty());

        mvc.perform(get("/article/admin/page").param("articleId", "42").param("status", "1"))
                .andExpect(status().isOk());

        verify(pages).getAdminFullPage(argThat(filter -> Integer.valueOf(42).equals(filter.getArticleId())
                && Integer.valueOf(1).equals(filter.getStatus())));
    }

    @Test
    void formerAdminDeleteRoutesDoNotReachArticleService() throws Exception {
        mvc.perform(delete("/article/admin/42"))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/article/admin/batch").contentType(MediaType.APPLICATION_JSON).content("[42]"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(moderation);
    }

    @Test
    void suspensionEndpointRequiresABodyAndForwardsTheReason() throws Exception {
        mvc.perform(put("/article/admin/42/unpublish").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(moderation);
        mvc.perform(put("/article/admin/42/unpublish").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"违反社区规则\"}"))
                .andExpect(status().isOk());
        verify(moderation).suspend(List.of(42), "违反社区规则");
    }

    @Test
    void restorationUsesTheSpecificDecisionAndGenericPublicationIsUnavailable() throws Exception {
        mvc.perform(put("/article/admin/42/publish")).andExpect(status().isNotFound());
        mvc.perform(put("/article/admin/42/restore").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"moderationId\":12}"))
                .andExpect(status().isOk());
        verify(moderation).restore(42, 12);
    }
}
