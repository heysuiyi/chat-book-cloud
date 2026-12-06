package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.FollowedTopicVO;
import com.putl.articleservice.controller.vo.ReaderTopicOptionVO;
import com.putl.articleservice.mapper.ReaderTopicFollowMapper;
import com.putl.articleservice.service.ReaderTopicFollowService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReaderTopicFollowControllerTest {

    private static final String PATH = "/article/reader-topics";
    private final ReaderTopicFollowMapper follows = mock(ReaderTopicFollowMapper.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ReaderTopicFollowController(new ReaderTopicFollowService(follows)))
            .setControllerAdvice(new ArticleExceptionHandler(), new GlobalExceptionHandler())
            .build();

    @AfterEach
    void clearReader() {
        UserContext.remove();
    }

    @Test
    void requires_sign_in_to_list_follow_or_unfollow() throws Exception {
        mvc.perform(get(PATH).param("userId", "19")).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/catalog").param("userId", "19")).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH + "/7").param("userId", "19")).andExpect(status().isUnauthorized());
        mvc.perform(delete(PATH + "/7").param("userId", "19")).andExpect(status().isUnauthorized());
        verifyNoInteractions(follows);
    }

    @Test
    void uses_only_the_signed_in_readers_identity() throws Exception {
        UserContext.setUser(UserInfo.builder().userId("23").build());
        when(follows.lockFollowableTopic(7)).thenReturn(7);
        when(follows.listActive(23)).thenReturn(List.of(new FollowedTopicVO(7, "TOPIC_REDIS", "Redis")));
        when(follows.listOptions(23)).thenReturn(List.of(new ReaderTopicOptionVO(7, "Redis", "缓存与存储", true)));

        mvc.perform(put(PATH + "/7").param("userId", "19")).andExpect(status().isOk());
        mvc.perform(get(PATH).param("userId", "19"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(7))
                .andExpect(jsonPath("$.data[0].code").value("TOPIC_REDIS"));
        mvc.perform(get(PATH + "/catalog").param("userId", "19"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(7))
                .andExpect(jsonPath("$.data[0].followed").value(true));
        mvc.perform(delete(PATH + "/7").param("userId", "19")).andExpect(status().isOk());
        verify(follows).add(23, 7);
        verify(follows).remove(23, 7);
    }

    @Test
    void validates_identifiers_and_rejects_unavailable_topics() throws Exception {
        UserContext.setUser(UserInfo.builder().userId("23").build());
        mvc.perform(put(PATH + "/0")).andExpect(status().isBadRequest());
        mvc.perform(put(PATH + "/unknown")).andExpect(status().isBadRequest());
        mvc.perform(delete(PATH + "/-1")).andExpect(status().isBadRequest());
        verifyNoInteractions(follows);
        when(follows.lockFollowableTopic(7)).thenReturn(null);
        mvc.perform(put(PATH + "/7")).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(404));
        verify(follows).lockFollowableTopic(7);
    }
}
