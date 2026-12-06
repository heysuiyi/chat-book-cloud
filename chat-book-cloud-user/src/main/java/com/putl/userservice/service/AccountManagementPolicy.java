package com.putl.userservice.service;

import com.putl.userservice.controller.vo.UserVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public class AccountManagementPolicy {
    private final int ownerUserId;

    public AccountManagementPolicy(@Value("${CHAT_BOOK_OWNER_USER_ID:0}") int ownerUserId) {
        this.ownerUserId = ownerUserId;
    }

    public boolean isActiveAdmin(UserVO user) {
        return user != null && "admin".equals(user.getRole()) && Integer.valueOf(0).equals(user.getStatus());
    }

    public Permissions permissionsFor(UserVO operator, UserVO target) {
        boolean owner = isOwner(target);
        if (!isActiveAdmin(operator) || owner || Objects.equals(operator.getUserId(), target.getUserId())) {
            return new Permissions(owner, false, false);
        }

        boolean operatorIsOwner = isOwner(operator);
        return new Permissions(false, operatorIsOwner, operatorIsOwner || "user".equals(target.getRole()));
    }

    private boolean isOwner(UserVO user) {
        return ownerUserId > 0 && Integer.valueOf(ownerUserId).equals(user.getUserId());
    }

    public record Permissions(boolean owner, boolean canChangeRole, boolean canChangeStatus) {}

    public static class Forbidden extends RuntimeException {
        public Forbidden(String message) {
            super(message);
        }
    }
}
