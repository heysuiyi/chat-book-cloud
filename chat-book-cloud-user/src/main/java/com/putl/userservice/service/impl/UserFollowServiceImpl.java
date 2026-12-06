package com.putl.userservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.putl.userservice.common.enums.FriendRelationEnum;
import com.putl.userservice.controller.vo.FollowCounts;
import com.putl.userservice.controller.vo.FollowPage;
import com.putl.userservice.controller.vo.FriendProfile;
import com.putl.userservice.mapper.FollowNotificationMapper;
import com.putl.userservice.mapper.UserFollowMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.mapper.entity.UserFollowDO;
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

    private static final int FOLLOW_PAGE_SIZE = 20;

    private final UserMapper userMapper;
    private final FollowNotificationMapper notificationMapper;

    @Override
    public FollowCounts getFollowCounts(Integer userId) {
        return baseMapper.findFollowCounts(userId);
    }

    @Override
    public FollowPage getFollowPage(Integer userId, boolean fans, String query, Integer before) {
        List<FollowPage.Item> rows = baseMapper.findFollowPage(userId, fans, query, before, FOLLOW_PAGE_SIZE + 1);
        if (rows.size() <= FOLLOW_PAGE_SIZE) {
            return new FollowPage(rows, null);
        }
        List<FollowPage.Item> page = List.copyOf(rows.subList(0, FOLLOW_PAGE_SIZE));
        return new FollowPage(page, page.get(page.size() - 1).relationId());
    }

    @Override
    @Transactional
    public String follow(Integer userId, Integer followId) {
        if (userId == null || followId == null) {
            return "参数错误";
        }
        if (userId.equals(followId)) {
            return "不能关注自己";
        }
        List<UserMapper.LockedUser> lockedUsers = userMapper.lockUserPair(userId, followId);
        if (lockedUsers.size() != 2 || lockedUsers.stream().noneMatch(
                user -> followId.equals(user.id()) && Integer.valueOf(0).equals(user.status()))) {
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

        return baseMapper.findRelation(userId, targetUserId);
    }

    @Override
    public List<Integer> getFriendList(Integer userId) {
        return baseMapper.findFriendIds(userId);
    }

    @Override
    public List<FriendProfile> getFriendProfiles(Integer userId) {
        return baseMapper.findFriendProfiles(userId);
    }
}
