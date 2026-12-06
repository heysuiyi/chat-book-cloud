package com.putl.userservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.userservice.common.enums.RoleEnum;
import com.putl.userservice.controller.AdminController;
import com.putl.userservice.controller.vo.UserVO;
import com.putl.userservice.mapper.AdminOperationLogMapper;
import com.putl.userservice.mapper.UserInfoMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.mapper.entity.AdminOperationLogDO;
import com.putl.userservice.mapper.entity.UserDO;
import com.putl.userservice.mapper.entity.UserInfoDO;
import com.putl.userservice.service.AccountManagementPolicy;
import com.putl.userservice.service.UserInfoService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AccountManagementTest {
    private static final int OWNER = 1;
    private static final int ADMIN = 2;
    private static final int PEER = 3;
    private static final int MEMBER = 4;

    private final UserMapper accounts = mock(UserMapper.class);
    private final UserInfoMapper profiles = mock(UserInfoMapper.class);
    private final AdminOperationLogMapper audit = mock(AdminOperationLogMapper.class);
    private final UserServiceImpl service = new UserServiceImpl(accounts, mock(UserInfoService.class), profiles,
            audit, new AccountManagementPolicy(OWNER));

    @BeforeAll
    static void initializeMyBatisMappings() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        TableInfoHelper.initTableInfo(assistant, UserDO.class);
        TableInfoHelper.initTableInfo(assistant, UserInfoDO.class);
    }

    @Test
    void ordinaryAdministratorsCanOnlyChangeMemberStatus() {
        account(OWNER, "admin", 0);
        account(ADMIN, "admin", 0);
        account(PEER, "admin", 0);
        account(MEMBER, "user", 0);

        assertForbidden(() -> service.updateUserRole(ADMIN, OWNER, RoleEnum.USER));
        assertForbidden(() -> service.updateUserRole(ADMIN, PEER, RoleEnum.USER));
        assertForbidden(() -> service.updateUserRole(ADMIN, MEMBER, RoleEnum.ADMIN));
        assertForbidden(() -> service.disableUser(ADMIN, OWNER));
        assertForbidden(() -> service.disableUser(ADMIN, PEER));
        assertForbidden(() -> service.enableUser(ADMIN, PEER));
        assertForbidden(() -> service.disableUser(ADMIN, ADMIN));
        verify(accounts, never()).update(any(), any());
        verifyNoInteractions(profiles, audit);

        service.disableUser(ADMIN, MEMBER);
        account(MEMBER, "user", 1);
        service.enableUser(ADMIN, MEMBER);
        verify(accounts, times(2)).update(isNull(), any());
        ArgumentCaptor<AdminOperationLogDO> logs = ArgumentCaptor.forClass(AdminOperationLogDO.class);
        verify(audit, times(2)).insert(logs.capture());
        assertThat(logs.getAllValues()).extracting(AdminOperationLogDO::getAction)
                .containsExactly("USER_DISABLE", "USER_ENABLE");
    }

    @Test
    void ownerCanManageOtherAccountsAndSuccessfulRetriesDoNotDuplicateAudit() {
        account(OWNER, "admin", 0);
        account(ADMIN, "admin", 0);

        assertForbidden(() -> service.updateUserRole(OWNER, OWNER, RoleEnum.USER));
        assertForbidden(() -> service.disableUser(OWNER, OWNER));
        service.updateUserRole(OWNER, ADMIN, RoleEnum.USER);
        account(ADMIN, "user", 0);
        service.updateUserRole(OWNER, ADMIN, RoleEnum.USER);
        service.updateUserRole(OWNER, ADMIN, RoleEnum.ADMIN);
        account(ADMIN, "admin", 0);
        service.disableUser(OWNER, ADMIN);

        verify(profiles, times(2)).update(isNull(), any());
        verify(accounts).update(isNull(), any());
        ArgumentCaptor<AdminOperationLogDO> logs = ArgumentCaptor.forClass(AdminOperationLogDO.class);
        verify(audit, times(3)).insert(logs.capture());
        assertThat(logs.getAllValues()).extracting(AdminOperationLogDO::getAction)
                .containsExactly("USER_ROLE_CHANGE", "USER_ROLE_CHANGE", "USER_DISABLE");
    }

    @Test
    void disabledAndDemotedOperatorsAreRejectedUsingCurrentAccountData() {
        account(ADMIN, "admin", 1);
        assertForbidden(() -> service.disableUser(ADMIN, MEMBER));
        account(ADMIN, "user", 0);
        assertForbidden(() -> service.enableUser(ADMIN, MEMBER));
        assertForbidden(() -> service.selectPage(ADMIN, 1, 20, null, null, null));
        verifyNoInteractions(profiles, audit);
    }

    @Test
    void accountListKeepsExistingFieldsAndExposesActionPermissions() {
        UserVO owner = account(OWNER, "admin", 0);
        account(ADMIN, "admin", 0);
        UserVO member = account(MEMBER, "user", 1);
        when(accounts.findUserPage(any(), isNull(), isNull(), isNull()))
                .thenReturn(new Page<UserVO>(1, 20, 2).setRecords(List.of(owner, member)));

        var records = new ObjectMapper().valueToTree(service.selectPage(ADMIN, 1, 20, null, null, null).getRecords());
        assertThat(records.get(0).path("userId").asInt()).isEqualTo(OWNER);
        assertThat(records.get(0).path("role").asText()).isEqualTo("admin");
        assertThat(records.get(0).path("permissions").path("owner").asBoolean()).isTrue();
        assertThat(records.get(0).path("permissions").path("canChangeStatus").asBoolean()).isFalse();
        assertThat(records.get(1).path("permissions").path("canChangeStatus").asBoolean()).isTrue();
        assertThat(records.get(1).path("permissions").path("canChangeRole").asBoolean()).isFalse();
        assertThat(new AccountManagementPolicy(0).permissionsFor(owner, member).canChangeRole()).isFalse();
    }

    @Test
    void accountRoleEndpointReturnsForbiddenWithoutWritingAnAuditEntry() throws Exception {
        account(OWNER, "admin", 0);
        account(ADMIN, "admin", 0);
        var mvc = MockMvcBuilders.standaloneSetup(new AdminController(service, null, audit)).build();
        UserContext.setUser(UserInfo.builder().userId(String.valueOf(ADMIN)).roles("ROLE_ADMIN").build());
        try {
            mvc.perform(put("/user/admin/{userId}/role", OWNER)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"USER\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        } finally {
            UserContext.remove();
        }
        verifyNoInteractions(profiles, audit);
    }

    private UserVO account(int id, String role, int status) {
        UserVO view = UserVO.builder().id(id).userId(id).role(role).status(status).build();
        when(accounts.findUserView(id)).thenReturn(view);
        return view;
    }

    private void assertForbidden(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(AccountManagementPolicy.Forbidden.class);
    }
}
