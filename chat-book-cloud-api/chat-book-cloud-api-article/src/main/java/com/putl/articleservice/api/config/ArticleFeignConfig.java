package com.putl.articleservice.api.config;

import feign.RequestInterceptor;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;

// 由 ArticleClient 单独注册，避免把文章工作区签名带给其他 Feign 客户端。
public class ArticleFeignConfig {
    public static final String WORKSPACE_DETAIL = "/draft/internal/article/detail";
    public static final String WORKSPACE_PAGE = "/draft/internal/article/page";

    @Bean
    public RequestInterceptor workspaceIdentity(
            @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}") String secret) {
        return request -> {
            if (!WORKSPACE_DETAIL.equals(request.path()) && !WORKSPACE_PAGE.equals(request.path())) return;
            var ids = request.queries().get("userId");
            if (ids == null || ids.size() != 1) return;
            String owner = ids.iterator().next();
            String caller = UserContext.getUserId();
            if (caller != null && !caller.equals(owner)) throw new IllegalArgumentException("工作区作者与当前用户不匹配");
            // 与 UserContextFilter 的无角色用户签名格式一致。
            request.header("X-User-Id", owner);
            request.header("X-Internal-Token", InternalTokenUtil.generateSignature(owner + "::null", secret));
        };
    }
}
