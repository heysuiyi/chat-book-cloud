package com.putl.userservice.controller;

import com.putl.userservice.api.dto.UserResult;
import com.putl.userservice.controller.vo.UserVO;
import com.putl.userservice.service.UserService;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserControllerTest {

    @Test
    void publicLookupsOmitAccountFieldsAndKeepThePublicUserId() throws Exception {
        UserService service = mock(UserService.class);
        UserVO account = UserVO.builder().id(3).userId(42).username("author")
                .email("private@example.test").status(1).role("admin").build();
        when(service.selectById(42)).thenReturn(account);
        when(service.selectByIds(List.of(42))).thenReturn(List.of(account));
        UserController controller = new UserController(service);
        var mapper = JsonUtil.getObjectMapper();

        var single = mapper.valueToTree(controller.getUserById(42).getData());
        var batch = mapper.valueToTree(controller.getUsersByIds(List.of(42)).getData());
        assertThat(batch.get(0)).isEqualTo(single);
        assertThat(single.has("email")).isFalse();
        assertThat(single.has("role")).isFalse();
        assertThat(single.has("status")).isFalse();
        assertThat(single.has("id")).isFalse();
        assertThat(mapper.treeToValue(single, UserResult.class).getId()).isEqualTo(42);
    }
}
