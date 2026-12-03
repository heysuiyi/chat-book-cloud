package com.putl.userservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.putl.userservice.mapper.entity.UserFollowDO;
import com.putl.userservice.common.enums.FriendRelationEnum;
import com.putl.userservice.mapper.FollowNotificationMapper;
import com.putl.userservice.mapper.UserFollowMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.service.UserFollowService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 用户关注服务实现类
 */
@Service
@RequiredArgsConstructor
public class UserFollowServiceImpl extends ServiceImpl<UserFollowMapper, UserFollowDO> implements UserFollowService {

    private final UserMapper userMapper;
    private final FollowNotificationMapper notificationMapper;

    @Override
    @Transactional
    public String follow(Integer userId, Integer followId) {
        if (userId == null || followId == null) {
            return "参数错误";
        }
        if (userId.equals(followId)) {
            return "不能关注自己";
        }
        if (userMapper.lockUserPair(userId, followId).size() != 2) {
            return "用户不存在";
        }
        if (!Integer.valueOf(0).equals(userMapper.selectById(followId).getStatus())) {
            return "用户不存在";
        }

        UserFollowDO existing = baseMapper.findIncludingDeleted(userId, followId);
        if (existing != null && Boolean.FALSE.equals(existing.getDeleted())) {
            return "已关注";
        }

        UserFollowDO reverse = baseMapper.selectOne(Wrappers.<UserFollowDO>lambdaQuery()
                .eq(UserFollowDO::getUserId, followId)
                .eq(UserFollowDO::getFollowId, userId));
        boolean mutual = reverse != null && !Integer.valueOf(2).equals(reverse.getStatus());
        int status = mutual ? 1 : 0;
        if (existing == null) {
            baseMapper.insert(UserFollowDO.builder().userId(userId).followId(followId)
                    .status(status).deleted(false).build());
        } else {
            baseMapper.restore(existing.getId(), status);
        }
        notificationMapper.insert(userId, followId, mutual);
        if (mutual) {
            reverse.setStatus(1);
            baseMapper.updateById(reverse);
            return "恭喜成为好友";
        }
        return "关注成功";
    }

    @Override
    @Transactional
    public String unfollow(Integer userId, Integer followId) {
        if (userId == null || followId == null) {
            return "参数错误";
        }
        userMapper.lockUserPair(userId, followId);
        UserFollowDO existing = baseMapper.selectOne(Wrappers.<UserFollowDO>lambdaQuery()
                .eq(UserFollowDO::getUserId, userId)
                .eq(UserFollowDO::getFollowId, followId));
        if (existing == null) {
            return "未关注该用户";
        }
        if (Integer.valueOf(1).equals(existing.getStatus())) {
            baseMapper.update(Wrappers.<UserFollowDO>lambdaUpdate()
                    .set(UserFollowDO::getStatus, 0)
                    .eq(UserFollowDO::getUserId, followId)
                    .eq(UserFollowDO::getFollowId, userId)
                    .eq(UserFollowDO::getStatus, 1));
        }
        baseMapper.deleteById(existing.getId());
        return "取消关注成功";
    }

    @Override
    public FriendRelationEnum checkFriendRelation(Integer userId, Integer targetUserId) {
        if (userId == null || targetUserId == null) {
            return FriendRelationEnum.Not_Friend;
        }

        // 查询 userId → targetUserId 的关注记录
        UserFollowDO myFollow = baseMapper.selectOne(
                Wrappers.<UserFollowDO>lambdaQuery()
                        .eq(UserFollowDO::getUserId, userId)
                        .eq(UserFollowDO::getFollowId, targetUserId));

        if (myFollow == null) {
            boolean followedByTarget = baseMapper.exists(Wrappers.<UserFollowDO>lambdaQuery()
                    .eq(UserFollowDO::getUserId, targetUserId)
                    .eq(UserFollowDO::getFollowId, userId)
                    .in(UserFollowDO::getStatus, 0, 1));
            return followedByTarget ? FriendRelationEnum.Followed_By : FriendRelationEnum.Not_Friend;
        }

        // 使用 status 字段判断是否为好友
        if (myFollow.getStatus() != null && myFollow.getStatus() == 1) {
            return FriendRelationEnum.Friend;
        }
        return FriendRelationEnum.Follow;
    }

    @Override
    public List<Integer> getFriendList(Integer userId) {
        List<UserFollowDO> list = baseMapper.selectList(
                Wrappers.<UserFollowDO>lambdaQuery()
                        .eq(UserFollowDO::getUserId, userId)
                        .eq(UserFollowDO::getStatus, 1));
        return list.stream().map(UserFollowDO::getFollowId).toList();
    }
}
