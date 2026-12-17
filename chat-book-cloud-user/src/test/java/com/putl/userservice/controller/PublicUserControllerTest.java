package com.putl.userservice.controller;

import com.putl.userservice.controller.vo.FollowCounts;
import com.putl.userservice.controller.vo.PublicUserProfile;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.service.UserFollowService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class PublicUserControllerTest {
    @Test
    void publicProfileIncludesAuthorCountsWithoutFollowLists() throws Exception {
        UserMapper users = mock(UserMapper.class);
        UserFollowService follows = mock(UserFollowService.class);
        when(users.findPublicProfile(23)).thenReturn(new PublicUserProfile(23, "作者", null, "简介"));
        when(follows.getFollowCounts(23)).thenReturn(new FollowCounts(14, 5));

        MockMvcBuilders.standaloneSetup(new PublicUserController(users, follows)).build()
                .perform(get("/user/profile/23"))
                .andExpect(jsonPath("$.data.userId").value(23))
                .andExpect(jsonPath("$.data.username").value("作者"))
                .andExpect(jsonPath("$.data.fansCount").value(14))
                .andExpect(jsonPath("$.data.followCount").value(5))
                .andExpect(jsonPath("$.data.email").doesNotExist());
    }
}
