package com.putl.userservice.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.putl.userservice.common.enums.RoleEnum;
import com.putl.userservice.controller.vo.UserVO;
import com.putl.userservice.mapper.AdminOperationLogMapper;
import com.putl.userservice.mapper.UserInfoMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.mapper.entity.AdminOperationLogDO;
import com.putl.userservice.mapper.entity.UserDO;
import com.putl.userservice.mapper.entity.UserInfoDO;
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
    public IPage<UserVO> selectPage(Integer page, Integer size, String keyword, String role, Integer status) {
        String normalizedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;
        RoleEnum roleEnum = parseRole(role);
        return userMapper.findUserPage(new Page<>(page, size), normalizedKeyword,
                roleEnum == null ? null : roleEnum.getCode(), status);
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
        UserInfoDO info = userInfoService.getByUserId(targetUserId);
        if (info == null) {
            throw new RuntimeException("用户不存在");
        }
        RoleEnum oldRole = info.getRole();
        info.setRole(roleEnum);
        userInfoService.update(info);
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
        UserDO user = this.getById(targetUserId);
        if (user == null) {
            throw new RuntimeException("用户不存在");
        }
        user.setStatus(1);
        this.updateById(user);
        insertOpLog(operatorId, "USER_DISABLE", "USER", targetUserId, null);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "userCache", key = "#targetUserId"),
            @CacheEvict(value = "userBatchCache", allEntries = true)
    })
    public void enableUser(Integer operatorId, Integer targetUserId) {
        UserDO user = this.getById(targetUserId);
        if (user == null) {
            throw new RuntimeException("用户不存在");
        }
        user.setStatus(0);
        this.updateById(user);
        insertOpLog(operatorId, "USER_ENABLE", "USER", targetUserId, null);
    }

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
        return RoleEnum.valueOf(role.trim().toUpperCase());
    }
}
