package com.putl.userservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.userservice.common.enums.RoleEnum;
import com.putl.userservice.mapper.UserInfoMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.mapper.entity.UserDO;
import com.putl.userservice.mapper.entity.UserInfoDO;
import com.putl.userservice.service.command.OAuthLoginCommand;
import com.putl.userservice.service.command.RegisterCommand;
import com.putl.userservice.service.login.AuthenticatedUser;
import com.putl.userservice.utils.PwdUtil;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AccountService {

    private static final int USER_STATUS_DISABLED = 1;

    private final UserMapper userMapper;
    private final UserInfoMapper userInfoMapper;
    private final CaptchaService captchaService;

    public UserDO getUserByUsernameOrEmail(String username, String email) {
        UserDO userDO = null;
        if (StringUtils.isNotBlank(username)) {
            UserInfoDO userInfo = userInfoMapper.selectOne(
                    Wrappers.lambdaQuery(UserInfoDO.class).eq(UserInfoDO::getUsername, username)
            );
            if (userInfo != null) {
                userDO = userMapper.selectById(userInfo.getUserId());
            }
        }

        if (userDO == null && StringUtils.isNotBlank(email)) {
            userDO = userMapper.selectOne(Wrappers.lambdaQuery(UserDO.class).eq(UserDO::getEmail, email));
        }

        if (userDO == null) {
            log.error("User not found");
            throw new AuthenticationException("User does not exist");
        }
        return userDO;
    }

    @Transactional
    public AuthenticatedUser register(RegisterCommand command) {
        if (!captchaService.verifyCaptcha(command.email(), command.captcha())) {
            throw new AuthenticationException("Verification code is invalid");
        }

        if (userMapper.selectOne(Wrappers.lambdaQuery(UserDO.class).eq(UserDO::getEmail, command.email())) != null) {
            log.error("Email already exists");
            throw new AuthenticationException("Email already exists");
        }

        if (userInfoMapper.selectOne(
                Wrappers.lambdaQuery(UserInfoDO.class).eq(UserInfoDO::getUsername, command.username())
        ) != null) {
            log.error("Username already exists");
            throw new AuthenticationException("Username already exists");
        }

        UserDO userDO = UserDO.builder()
                .email(command.email())
                .password(PwdUtil.hashPassword(command.password()))
                .status(0)
                .build();
        userMapper.insert(userDO);

        UserInfoDO userInfo = UserInfoDO.builder()
                .userId(userDO.getId())
                .username(command.username())
                .role(RoleEnum.USER)
                .build();
        userInfoMapper.insert(userInfo);

        return new AuthenticatedUser(userDO.getId(), userInfo);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "userCache", key = "#result.userId()"),
            @CacheEvict(value = "userBatchCache", allEntries = true)
    })
    public AuthenticatedUser oauth2Login(OAuthLoginCommand user) {
        UserDO existingUser = userMapper.selectOne(Wrappers.lambdaQuery(UserDO.class).eq(UserDO::getEmail, user.email()));

        if (existingUser != null) {
            ensureUserEnabled(existingUser);
            UserInfoDO userInfo = getUserProfile(existingUser.getId());
            if (userInfo != null) {
                boolean updated = false;
                if (user.username() != null && !user.username().equals(userInfo.getUsername())) {
                    userInfo.setUsername(user.username());
                    updated = true;
                }
                if (user.photo() != null && !user.photo().equals(userInfo.getPhoto())) {
                    userInfo.setPhoto(user.photo());
                    updated = true;
                }
                if (updated) {
                    userInfoMapper.updateById(userInfo);
                }
            }
            return new AuthenticatedUser(existingUser.getId(), userInfo);
        }

        UserDO newUser = UserDO.builder()
                .email(user.email())
                .password(PwdUtil.hashPassword(""))
                .status(0)
                .build();
        userMapper.insert(newUser);

        UserInfoDO userInfo = UserInfoDO.builder()
                .userId(newUser.getId())
                .username(user.username() != null ? user.username() : "user_" + newUser.getId())
                .photo(user.photo())
                .role(RoleEnum.USER)
                .build();
        userInfoMapper.insert(userInfo);

        log.info("OAuth user registered: {}, provider: {}", user.email(), user.loginMethod());
        return new AuthenticatedUser(newUser.getId(), userInfo);
    }

    public UserInfoDO getUserProfile(Integer userId) {
        return userInfoMapper.selectOne(Wrappers.lambdaQuery(UserInfoDO.class).eq(UserInfoDO::getUserId, userId));
    }

    public AuthenticatedUser loadEnabledUser(Integer userId) {
        UserDO user = userMapper.selectById(userId);
        if (user == null) {
            throw new AuthenticationException("User does not exist");
        }
        ensureUserEnabled(user);
        return new AuthenticatedUser(userId, getUserProfile(userId));
    }

    public void ensureUserEnabled(UserDO userDO) {
        if (userDO != null && Integer.valueOf(USER_STATUS_DISABLED).equals(userDO.getStatus())) {
            throw new AuthenticationException("Account has been disabled");
        }
    }
}
