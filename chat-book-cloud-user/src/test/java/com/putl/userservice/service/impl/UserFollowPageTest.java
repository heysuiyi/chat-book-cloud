package com.putl.userservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.putl.userservice.controller.vo.FollowPage;
import com.putl.userservice.mapper.FollowNotificationMapper;
import com.putl.userservice.mapper.UserFollowMapper;
import com.putl.userservice.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserFollowPageTest {
    @Test
    void rendersTheRequestedRelationshipDirectionAndBindsTheSearchTerm() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(UserFollowMapper.class);
        var statement = configuration.getMappedStatement(UserFollowMapper.class.getName() + ".findFollowPage");
        var fans = statement.getBoundSql(Map.of("userId", 7, "fans", true, "query", "作者", "before", 80, "limit", 21));
        var following = statement.getBoundSql(Map.of("userId", 7, "fans", false, "query", "", "limit", 21));

        assertThat(fans.getSql()).contains("u.id = f.user_id", "AND f.follow_id = ?", "f.id < ?",
                "LOCATE(?, p.username)", "f.deleted = 0 AND f.status IN (0, 1)").doesNotContain("作者");
        assertThat(following.getSql()).contains("u.id = f.follow_id", "AND f.user_id = ?")
                .doesNotContain("LOCATE", "f.id < ?");
    }

    @Test
    void usesTheLastReturnedRowAsTheCursorWithoutSkippingTheExtraRow() {
        var mapper = mock(UserFollowMapper.class);
        var service = new UserFollowServiceImpl(mock(UserMapper.class), mock(FollowNotificationMapper.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        List<FollowPage.Item> rows = IntStream.iterate(100, id -> id - 1).limit(21)
                .mapToObj(id -> new FollowPage.Item(id, id, "用户", null, null, false)).toList();
        when(mapper.findFollowPage(7, true, "", null, 21)).thenReturn(rows);
        when(mapper.findFollowPage(7, true, "", 81, 21)).thenReturn(rows.subList(20, 21));

        FollowPage first = service.getFollowPage(7, true, "", null);
        assertThat(first.items()).hasSize(20);
        assertThat(first.nextCursor()).isEqualTo(81);

        FollowPage last = service.getFollowPage(7, true, "", first.nextCursor());
        assertThat(last.items()).containsExactly(rows.get(20));
        assertThat(last.nextCursor()).isNull();
    }
}
