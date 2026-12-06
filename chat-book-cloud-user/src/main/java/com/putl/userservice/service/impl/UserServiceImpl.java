package com.putl.userservice.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.putl.userservice.common.enums.RoleEnum;
import com.putl.userservice.controller.vo.AdminAccountVO;
import com.putl.userservice.controller.vo.UserVO;
import com.putl.userservice.mapper.AdminOperationLogMapper;
import com.putl.userservice.mapper.UserInfoMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.mapper.entity.AdminOperationLogDO;
import com.putl.userservice.mapper.entity.UserDO;
import com.putl.userservice.mapper.entity.UserInfoDO;
import com.putl.userservice.service.AccountManagementPolicy;
import com.putl.userservice.service.UserInfoService;
import com.putl.userservice.service.UserService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, UserDO> implements UserService {
    private static final int USER_VIEW_BATCH_SIZE = 500;

    private final UserMapper userMapper;
    private final UserInfoService userInfoService;
    private final UserInfoMapper userInfoMapper;
    private final AdminOperationLogMapper adminOperationLogMapper;
    private final AccountManagementPolicy accountManagementPolicy;

    @Override
    @Cacheable(value = "userCache", key = "#id", unless = "#result == null")
    public UserVO selectById(int id) {
        UserVO user = userMapper.findUserView(id);
        if (user == null) {
            throw new RuntimeException("用户账号信息未找到(user缺失)，请联系管理员");
        }
        if (user.getId() != null) {
            return user;
        }

        log.warn("user_info missing for userId={}, creating a default profile", id);
        userInfoService.save(UserInfoDO.builder()
                .userId(id)
                .username("user_" + id)
                .role(RoleEnum.USER)
                .build());

        user = userMapper.findUserView(id);
        if (user == null || user.getId() == null) {
            throw new RuntimeException("用户信息未找到(user_info创建失败)，请联系管理员");
        }
        return user;
    }

    @Override
    @Cacheable(
            value = "userBatchCache",
            key = "'ids:' + T(org.springframework.util.StringUtils).collectionToCommaDelimitedString(#ids)",
            condition = "#ids != null && !#ids.isEmpty()",
            unless = "#result == null || #result.isEmpty()"
    )
    public List<UserVO> selectByIds(List<Integer> ids) {
        List<UserVO> result = new ArrayList<>();
        if (ids == null || ids.isEmpty()) {
            return result;
        }

        List<Integer> distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        Map<Integer, UserVO> usersById = new HashMap<>();
        for (int start = 0; start < distinctIds.size(); start += USER_VIEW_BATCH_SIZE) {
            int end = start + Math.min(USER_VIEW_BATCH_SIZE, distinctIds.size() - start);
            for (UserVO user : userMapper.findUserViews(distinctIds.subList(start, end))) {
                usersById.put(user.getUserId(), user);
            }
        }

        for (Integer id : ids) {
            UserVO user = usersById.get(id);
            if (user != null) {
                result.add(user);
            }
        }
        return result;
    }

    @Override
    public IPage<AdminAccountVO> selectPage(Integer operatorId, Integer page, Integer size, String keyword,
                                           String role, Integer status) {
        UserVO operator = requireActiveAdmin(operatorId);
        String normalizedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;
        RoleEnum roleEnum = parseRole(role);
        return userMapper.findUserPage(new Page<>(page, size), normalizedKeyword,
                roleEnum == null ? null : roleEnum.getCode(), status)
                .convert(target -> new AdminAccountVO(target, accountManagementPolicy.permissionsFor(operator, target)));
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "userCache", key = "#p0"),
            @CacheEvict(value = "userBatchCache", allEntries = true)
    })
    public void updateUser(Integer currentUserId, UserVO userVO) {
        if (currentUserId == null) {
            throw new IllegalStateException("用户信息未找到，请重新登录");
        }

        UserInfoDO existing = userInfoService.getByUserId(currentUserId);
        UserInfoDO duplicateUsername = userInfoMapper.selectOne(Wrappers.<UserInfoDO>lambdaQuery()
                .eq(UserInfoDO::getUsername, userVO.getUsername())
                .ne(UserInfoDO::getUserId, currentUserId));
        if (duplicateUsername != null) {
            throw new IllegalArgumentException("用户名已存在");
        }

        if (existing == null) {
            userInfoService.save(UserInfoDO.builder()
                    .userId(currentUserId)
                    .username(userVO.getUsername())
                    .photo(userVO.getPhoto())
                    .profile(userVO.getProfile())
                    .role(RoleEnum.USER)
                    .build());
            return;
        }

        existing.setUsername(userVO.getUsername());
        existing.setPhoto(userVO.getPhoto());
        existing.setProfile(userVO.getProfile());
        userInfoService.update(existing);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "userCache", key = "#targetUserId"),
            @CacheEvict(value = "userBatchCache", allEntries = true)
    })
    public void updateUserRole(Integer operatorId, Integer targetUserId, RoleEnum roleEnum) {
        ManagedAccount account = lockManagedAccount(operatorId, targetUserId);
        if (!account.permissions().canChangeRole()) {
            throw new AccountManagementPolicy.Forbidden("只有站点所有者可以调整其他账号的角色。");
        }
        RoleEnum oldRole = parseRole(account.target().getRole());
        if (oldRole == roleEnum) {
            return;
        }
        userInfoMapper.update(null, Wrappers.<UserInfoDO>lambdaUpdate()
                .eq(UserInfoDO::getUserId, targetUserId)
                .set(UserInfoDO::getRole, roleEnum.getCode()));
        insertOpLog(operatorId, "USER_ROLE_CHANGE", "USER", targetUserId,
                Map.of("oldRole", oldRole.name(), "newRole", roleEnum.name()));
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "userCache", key = "#targetUserId"),
            @CacheEvict(value = "userBatchCache", allEntries = true)
    })
    public void disableUser(Integer operatorId, Integer targetUserId) {
        updateAccountStatus(operatorId, targetUserId, 1, "USER_DISABLE");
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "userCache", key = "#targetUserId"),
            @CacheEvict(value = "userBatchCache", allEntries = true)
    })
    public void enableUser(Integer operatorId, Integer targetUserId) {
        updateAccountStatus(operatorId, targetUserId, 0, "USER_ENABLE");
    }

    private void updateAccountStatus(Integer operatorId, Integer targetUserId, int status, String action) {
        ManagedAccount account = lockManagedAccount(operatorId, targetUserId);
        if (!account.permissions().canChangeStatus()) {
            throw new AccountManagementPolicy.Forbidden("当前账号无权调整该账号的状态。");
        }
        if (Integer.valueOf(status).equals(account.target().getStatus())) {
            return;
        }
        userMapper.update(null, Wrappers.<UserDO>lambdaUpdate()
                .eq(UserDO::getId, targetUserId)
                .set(UserDO::getStatus, status));
        insertOpLog(operatorId, action, "USER", targetUserId, null);
    }

    private ManagedAccount lockManagedAccount(Integer operatorId, Integer targetUserId) {
        userMapper.lockUserPair(operatorId, targetUserId);
        UserVO operator = requireActiveAdmin(operatorId);
        UserVO target = userMapper.findUserView(targetUserId);
        if (target == null || target.getId() == null) {
            throw new IllegalArgumentException("用户不存在或资料尚未初始化");
        }
        return new ManagedAccount(target, accountManagementPolicy.permissionsFor(operator, target));
    }

    @Override
    public UserVO requireActiveAdmin(Integer operatorId) {
        UserVO operator = userMapper.findUserView(operatorId);
        if (!accountManagementPolicy.isActiveAdmin(operator)) {
            throw new AccountManagementPolicy.Forbidden("当前账号没有账号管理权限。");
        }
        return operator;
    }

    private record ManagedAccount(UserVO target, AccountManagementPolicy.Permissions permissions) {}

    private void insertOpLog(Integer operatorId, String action, String targetType,
            Integer targetId, Map<String, Object> detail) {
        AdminOperationLogDO logDO = AdminOperationLogDO.builder()
                .operatorId(operatorId)
                .operatorName(UserContext.getUsername())
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .detail(detail != null ? JsonUtil.toJsonString(detail) : null)
                .ip(UserContext.getClientIp())
                .createTime(LocalDateTime.now())
                .build();
        adminOperationLogMapper.insert(logDO);
    }

    private RoleEnum parseRole(String role) {
        if (!StringUtils.hasText(role)) {
            return null;
        }
        return RoleEnum.valueOf(role.trim().toUpperCase(Locale.ROOT));
    }
}
