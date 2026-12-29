package com.putl.agentservice.session;

import fun.amireux.chat.book.framework.common.context.UserContext;

final class SessionOwner {
    private SessionOwner() {}

    static int currentUserId() {
        try {
            int id = Integer.parseInt(UserContext.getUserId());
            if (id > 0) return id;
        } catch (NumberFormatException ignored) {
            // A missing or malformed identity cannot own a session or workspace.
        }
        throw new IllegalArgumentException("请先登录");
    }
}
