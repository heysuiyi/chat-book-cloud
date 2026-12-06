package com.putl.userservice.controller;

import com.putl.userservice.common.enums.FriendRelationEnum;
import com.putl.userservice.controller.vo.FollowCounts;
import com.putl.userservice.controller.vo.FollowNotification;
import com.putl.userservice.controller.vo.FollowPage;
import com.putl.userservice.controller.vo.FriendProfile;
import com.putl.userservice.mapper.FollowNotificationMapper;
import com.putl.userservice.service.UserFollowService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 社交关系控制器
 */
@Tag(name = "社交关系")
@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
public class UserRelationController {

    private final UserFollowService userFollowService;
    private final FollowNotificationMapper notificationMapper;

    @Operation(summary = "获取当前用户的粉丝数和关注数")
    @GetMapping("/follow/counts")
    public CommonResult<FollowCounts> getFollowCounts() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        return CommonResult.success(userFollowService.getFollowCounts(Integer.valueOf(userId)));
    }

    @Operation(summary = "查询当前用户的粉丝或关注列表")
    @GetMapping("/follow/list")
    public CommonResult<FollowPage> getFollowPage(@RequestParam(defaultValue = "false") boolean fans,
                                                  @RequestParam(defaultValue = "") String query,
                                                  @RequestParam(required = false) Integer before) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        String keyword = query.strip();
        if (keyword.length() > 80 || (before != null && before < 1)) {
            return CommonResult.error(400, "搜索词或分页参数无效");
        }
        return CommonResult.success(userFollowService.getFollowPage(Integer.valueOf(userId), fans, keyword, before));
    }

    @Operation(summary = "关注用户")
    @PostMapping("/follow/{followId}")
    public CommonResult<String> follow(
            @Parameter(description = "被关注者用户ID") @PathVariable Integer followId) {
        String userIdStr = UserContext.getUserId();
        if (userIdStr == null) {
            return CommonResult.error(401, "用户未登录");
        }
        Integer userId = Integer.parseInt(userIdStr);
        String result = userFollowService.follow(userId, followId);
        if ("用户不存在".equals(result)) {
            return CommonResult.error(404, result);
        }
        if ("不能关注自己".equals(result) || "参数错误".equals(result)) {
            return CommonResult.error(400, result);
        }
        return CommonResult.success(result);
    }

    @GetMapping("/follow/notifications")
    public CommonResult<List<FollowNotification>> getFollowNotifications() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        return CommonResult.success(notificationMapper.findRecent(Integer.valueOf(userId)));
    }

    @Operation(summary = "取消关注")
    @DeleteMapping("/follow/{followId}")
    public CommonResult<String> unfollow(
            @Parameter(description = "被关注者用户ID") @PathVariable Integer followId) {
        String userIdStr = UserContext.getUserId();
        if (userIdStr == null) {
            return CommonResult.error(401, "用户未登录");
        }
        Integer userId = Integer.parseInt(userIdStr);
        String result = userFollowService.unfollow(userId, followId);
        return CommonResult.success(result);
    }

    @Operation(summary = "查询与目标用户的关注关系")
    @GetMapping("/relation/{targetUserId}")
    public CommonResult<Integer> getRelation(
            @Parameter(description = "目标用户ID") @PathVariable Integer targetUserId) {
        String userIdStr = UserContext.getUserId();
        if (userIdStr == null) {
            return CommonResult.error(401, "用户未登录");
        }
        Integer userId = Integer.parseInt(userIdStr);
        FriendRelationEnum relation = userFollowService.checkFriendRelation(userId, targetUserId);
        return CommonResult.success(relation.getCode());
    }

    @Operation(summary = "获取好友列表")
    @GetMapping("/friends")
    public CommonResult<List<Integer>> getFriendList() {
        String userIdStr = UserContext.getUserId();
        if (userIdStr == null) {
            return CommonResult.error(401, "用户未登录");
        }
        Integer userId = Integer.parseInt(userIdStr);
        List<Integer> list = userFollowService.getFriendList(userId);
        return CommonResult.success(list);
    }

    @Operation(summary = "获取详细好友列表")
    @GetMapping("/friends/detailed")
    public CommonResult<List<FriendProfile>> getFriendListDetailed() {
        String userIdStr = UserContext.getUserId();
        if (userIdStr == null) {
            return CommonResult.error(401, "用户未登录");
        }
        Integer userId = Integer.parseInt(userIdStr);
        return CommonResult.success(userFollowService.getFriendProfiles(userId));
    }
}
