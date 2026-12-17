package com.putl.userservice.controller;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.putl.userservice.controller.vo.FollowCounts;
import com.putl.userservice.controller.vo.PublicUserProfile;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.service.UserFollowService;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
public class PublicUserController {
    private static final int PAGE_SIZE = 20;
    private final UserMapper userMapper;
    private final UserFollowService followService;

    @GetMapping("/profile/{id}")
    public CommonResult<AuthorProfile> getProfile(@PathVariable Integer id) {
        PublicUserProfile profile = userMapper.findPublicProfile(id);
        if (profile == null) return CommonResult.error(404, "用户不存在");
        return CommonResult.success(new AuthorProfile(profile, followService.getFollowCounts(id)));
    }

    public record AuthorProfile(@JsonUnwrapped PublicUserProfile user, @JsonUnwrapped FollowCounts counts) {
    }

    @GetMapping("/search")
    public CommonResult<SearchResult> search(@RequestParam String keyword,
                                              @RequestParam(defaultValue = "1") int page) {
        String query = keyword.strip();
        if (query.isEmpty() || query.length() > 64 || page < 1) {
            return CommonResult.error(400, "请输入 1 到 64 个字符的用户名或用户 ID");
        }
        Integer userId = query.matches("[0-9]{1,10}") && Long.parseLong(query) <= Integer.MAX_VALUE
                ? Integer.valueOf(query) : null;
        List<PublicUserProfile> profiles = userMapper.searchPublicProfiles(
                query, userId, PAGE_SIZE + 1, (page - 1L) * PAGE_SIZE);
        return CommonResult.success(new SearchResult(
                profiles.subList(0, Math.min(profiles.size(), PAGE_SIZE)), profiles.size() > PAGE_SIZE));
    }

    public record SearchResult(List<PublicUserProfile> users, boolean hasMore) {
    }
}
