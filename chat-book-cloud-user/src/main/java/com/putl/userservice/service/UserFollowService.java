package com.putl.userservice.service;

import com.putl.userservice.common.enums.FriendRelationEnum;
import com.putl.userservice.controller.vo.FollowCounts;
import com.putl.userservice.controller.vo.FollowPage;
import com.putl.userservice.controller.vo.FriendProfile;

import java.util.List;

/**
 * 用户关注服务接口
 */
public interface UserFollowService {

    FollowCounts getFollowCounts(Integer userId);

    FollowPage getFollowPage(Integer userId, boolean fans, String query, Integer before);

    /**
     * 关注用户
     * @param userId 关注者用户ID
     * @param followId 被关注者用户ID
     * @return 操作结果
     */
    String follow(Integer userId, Integer followId);

    /**
     * 取消关注
     * @param userId 关注者用户ID
     * @param followId 被关注者用户ID
     * @return 操作结果
     */
    String unfollow(Integer userId, Integer followId);

    /**
     * 检查好友关系
     * @param userId 当前用户ID
     * @param targetUserId 目标用户ID
     * @return 关系枚举
     */
    FriendRelationEnum checkFriendRelation(Integer userId, Integer targetUserId);

    /**
     * 获取好友列表（互相关注）
     * @param userId 用户ID
     * @return 好友用户ID列表
     */
    List<Integer> getFriendList(Integer userId);

    List<FriendProfile> getFriendProfiles(Integer userId);
}
