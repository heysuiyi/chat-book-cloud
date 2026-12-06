package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.ArticleNotInterestedVO;
import com.putl.articleservice.mapper.ArticleNotInterestedMapper;
import com.putl.articleservice.service.ArticleNotInterestedService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ArticleNotInterestedControllerTest {

    private static final String PATH = "/article/recommendation-feedback/not-interested/";
    private final ArticleNotInterestedMapper rows = mock(ArticleNotInterestedMapper.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ArticleNotInterestedController(new ArticleNotInterestedService(rows)))
            .setControllerAdvice(new ArticleExceptionHandler(), new GlobalExceptionHandler())
            .build();

    @AfterEach
    void clearReader() {
        UserContext.remove();
    }

    @Test
    void requires_login_for_read_save_and_undo() throws Exception {
        mvc.perform(get("/article/recommendation-feedback/not-interested").param("userId", "18"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "72").param("userId", "18")).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH + "72").param("userId", "18")).andExpect(status().isUnauthorized());
        mvc.perform(delete(PATH + "72").param("userId", "18")).andExpect(status().isUnauthorized());
        verifyNoInteractions(rows);
    }

    @Test
    void scopes_every_operation_to_the_signed_in_reader() throws Exception {
        UserContext.setUser(UserInfo.builder().userId("26").build());
        when(rows.lockPublicArticle(72)).thenReturn(72);
        when(rows.contains(26, 72)).thenReturn(true);

        mvc.perform(put(PATH + "72").param("userId", "18")).andExpect(status().isOk());
        mvc.perform(get(PATH + "72").param("userId", "18"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
        mvc.perform(delete(PATH + "72").param("userId", "18")).andExpect(status().isOk());
        verify(rows).lockPublicArticle(72);
        verify(rows).save(26, 72);
        verify(rows).contains(26, 72);
        verify(rows).remove(26, 72);
        verifyNoMoreInteractions(rows);
    }

    @Test
    void lists_feedback_for_the_current_reader_with_safe_article_fields() throws Exception {
        UserContext.setUser(UserInfo.builder().userId("26").build());
        var markedAt = LocalDateTime.parse("2026-12-06T12:00:00");
        when(rows.count(26)).thenReturn(5L);
        when(rows.selectPage(26, 2, 2)).thenReturn(List.of(
                new ArticleNotInterestedVO(72, markedAt, true, "Public article"),
                new ArticleNotInterestedVO(73, markedAt, false, null)));

        mvc.perform(get("/article/recommendation-feedback/not-interested")
                        .param("pageNo", "2").param("pageSize", "2").param("userId", "18"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.list[0].articleId").value(72))
                .andExpect(jsonPath("$.data.list[0].title").value("Public article"))
                .andExpect(jsonPath("$.data.list[1].available").value(false))
                .andExpect(jsonPath("$.data.list[1].title").doesNotExist());
        verify(rows).count(26);
        verify(rows).selectPage(26, 2, 2);
        verifyNoMoreInteractions(rows);
    }

    @Test
    void rejects_invalid_pagination_and_defaults_to_the_first_page() throws Exception {
        UserContext.setUser(UserInfo.builder().userId("26").build());
        String listPath = "/article/recommendation-feedback/not-interested";
        mvc.perform(get(listPath).param("pageNo", "0")).andExpect(status().isBadRequest());
        mvc.perform(get(listPath).param("pageSize", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(listPath).param("pageSize", "invalid")).andExpect(status().isBadRequest());
        verifyNoInteractions(rows);

        when(rows.count(26)).thenReturn(1L);
        mvc.perform(get(listPath)).andExpect(status().isOk());
        verify(rows).selectPage(26, 0, 20);
    }

    @Test
    void validates_identifiers_and_handles_unavailable_articles() throws Exception {
        UserContext.setUser(UserInfo.builder().userId("26").build());
        mvc.perform(put(PATH + "0")).andExpect(status().isBadRequest());
        mvc.perform(get(PATH + "unknown")).andExpect(status().isBadRequest());
        mvc.perform(delete(PATH + "-1")).andExpect(status().isBadRequest());
        verifyNoInteractions(rows);

        when(rows.lockPublicArticle(72)).thenReturn(null);
        mvc.perform(put(PATH + "72")).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(404));
        verify(rows).lockPublicArticle(72);
        verifyNoMoreInteractions(rows);
    }
}
