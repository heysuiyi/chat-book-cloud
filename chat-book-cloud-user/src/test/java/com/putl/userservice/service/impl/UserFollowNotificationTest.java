package com.putl.userservice.service.impl;

import com.putl.userservice.mapper.FollowNotificationMapper;
import com.putl.userservice.mapper.UserFollowMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.mapper.entity.UserFollowDO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserFollowNotificationTest {
    private final UserMapper users = mock(UserMapper.class);
    private final UserFollowMapper relations = mock(UserFollowMapper.class);
    private final FollowNotificationMapper notifications = mock(FollowNotificationMapper.class);
    private final UserFollowServiceImpl service = new UserFollowServiceImpl(users, notifications);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", relations);
        when(users.lockUserPair(1, 2)).thenReturn(
                List.of(new UserMapper.LockedUser(1, 0), new UserMapper.LockedUser(2, 0)));
    }

    @Test
    void createsNotificationForTargetOnFirstFollow() {
        assertThat(service.follow(1, 2)).isEqualTo("关注成功");
        verify(notifications).insert(1, 2, false);
    }

    @Test
    void skipsNotificationWhenAlreadyFollowing() {
        when(relations.findIncludingDeleted(1, 2)).thenReturn(UserFollowDO.builder().deleted(false).build());

        assertThat(service.follow(1, 2)).isEqualTo("已关注");
        verifyNoInteractions(notifications);
    }

    @Test
    void rejectsDisabledTargetUsingLockedStatus() {
        when(users.lockUserPair(2, 1)).thenReturn(
                List.of(new UserMapper.LockedUser(1, 1), new UserMapper.LockedUser(2, 0)));

        assertThat(service.follow(2, 1)).isEqualTo("用户不存在");
        verifyNoInteractions(relations, notifications);
    }

    @Test
    void recordsMutualFollowWhenRestoringPreviousFollow() {
        UserFollowDO reverse = UserFollowDO.builder().id(8).status(0).deleted(false).build();
        when(relations.findIncludingDeleted(1, 2))
                .thenReturn(UserFollowDO.builder().id(6).deleted(true).build());
        when(relations.selectOne(any())).thenReturn(reverse);

        assertThat(service.follow(1, 2)).isEqualTo("恭喜成为好友");
        assertThat(reverse.getStatus()).isEqualTo(1);
        verify(relations).restore(6, 1);
        verify(relations).updateById(reverse);
        verify(notifications).insert(1, 2, true);
    }
}
