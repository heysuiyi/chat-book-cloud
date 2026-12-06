package com.putl.userservice.api;

import com.putl.userservice.api.dto.FollowingPage;
import com.putl.userservice.api.dto.UserResult;
import com.putl.userservice.api.fallback.UserClientFallback;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@FeignClient(name = "chat-book-cloud-user", fallbackFactory = UserClientFallback.class)
public interface UserClient {

    String USER_SERVICE_URL = "user/";
    int MUTUAL_FOLLOW = 1;

    @GetMapping(USER_SERVICE_URL + "relation/{targetUserId}")
    CommonResult<Integer> getFriendRelation(@PathVariable("targetUserId") Integer targetUserId);

    @GetMapping(USER_SERVICE_URL + "byId")
    CommonResult<UserResult> getUserById(@RequestParam Integer id);

    @PostMapping(USER_SERVICE_URL + "byIds")
    CommonResult<List<UserResult>> getUsersByIds(@RequestBody List<Integer> ids);

    @GetMapping(USER_SERVICE_URL + "follow/list")
    CommonResult<FollowingPage> getFollowingFirstPage(@RequestHeader("X-User-Id") String userId,
                                                       @RequestHeader("X-Internal-Token") String internalToken);
}
