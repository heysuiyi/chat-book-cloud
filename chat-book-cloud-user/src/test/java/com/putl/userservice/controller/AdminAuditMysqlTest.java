package com.putl.userservice.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.userservice.mapper.AdminOperationLogMapper;
import com.putl.userservice.mapper.UserInfoMapper;
import com.putl.userservice.mapper.UserMapper;
import com.putl.userservice.service.AccountManagementPolicy;
import com.putl.userservice.service.UserInfoService;
import com.putl.userservice.service.impl.UserServiceImpl;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import fun.amireux.chat.book.framework.mybatis.config.MybatisPlusConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "ADMIN_AUDIT_MYSQL_URL", matches = ".+")
class AdminAuditMysqlTest {
    private static final String SECRET = "local-audit-signature-test";
    private static final String PAGE = "/user/admin/operation-log/page";
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void recordsActualAccountChangeAndFiltersAcrossAdministrativeDomains() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("ADMIN_AUDIT_MYSQL_URL"),
                System.getenv("ADMIN_AUDIT_MYSQL_USER"), System.getenv("ADMIN_AUDIT_MYSQL_PASSWORD"));
        var sql = new JdbcTemplate(source);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setMapperLocations(new ClassPathResource("mapper/UserMapper.xml"));
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor());
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(UserInfoMapper.class);
        sessions.getConfiguration().addMapper(AdminOperationLogMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var logs = template.getMapper(AdminOperationLogMapper.class);
        var users = new UserServiceImpl(template.getMapper(UserMapper.class), mock(UserInfoService.class),
                template.getMapper(UserInfoMapper.class), logs, new AccountManagementPolicy(721));
        var mvc = MockMvcBuilders.standaloneSetup(new AdminController(users, null, logs),
                new InternalAdminAuditController(logs, json, SECRET)).build();

        var transactions = new DataSourceTransactionManager(source);
        var transaction = transactions.getTransaction(new DefaultTransactionDefinition());
        try {
            sql.update("""
                    INSERT INTO user (id,email) VALUES (721,'audit-admin@example.invalid'),(722,'audit-member@example.invalid')
                    """);
            sql.update("""
                    INSERT INTO user_info (user_id,username,role) VALUES (721,'audit-admin',1),(722,'audit-member',0)
                    """);
            UserContext.setUser(UserInfo.builder().userId("721").username("audit-admin").roles("ROLE_ADMIN").build());
            var account = start("USER_DISABLE", "USER", List.of(new AdminAudit.Target(722, null)));
            submit(mvc, "start", account);
            mvc.perform(put("/user/admin/722/disable")).andExpect(status().isOk());
            submit(mvc, "finish", new AdminAudit.Finish(account.requestId(), AdminAudit.Result.SUCCESS, 200, null));

            var article = start("ARTICLE_APPROVE", "ARTICLE",
                    List.of(new AdminAudit.Target(31, null), new AdminAudit.Target(32, null)));
            mvc.perform(post(AdminAudit.PATH + "/start").contentType("application/json")
                    .content(json.writeValueAsString(article))).andExpect(status().isForbidden());
            submit(mvc, "start", article);
            submit(mvc, "start", article);
            submit(mvc, "finish", new AdminAudit.Finish(article.requestId(), AdminAudit.Result.SUCCESS, 200, null));
            record(mvc, "COMMENT_HIDE", "COMMENT", new AdminAudit.Target(26, null), AdminAudit.Result.DENIED, 403);
            record(mvc, "TAG_DELETE", "TAG", new AdminAudit.Target(70, null), AdminAudit.Result.FAILED, 409);
            record(mvc, "MODEL_CHANNEL_CREATE", "MODEL_CHANNEL", new AdminAudit.Target(null, "demo/main"),
                    AdminAudit.Result.SUCCESS, 200);
            submit(mvc, "start", start("MODEL_STATUS", "MODEL", List.of(new AdminAudit.Target(90, null))));

            mvc.perform(get(PAGE).param("operatorId", "721").param("size", "2"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(7))
                    .andExpect(jsonPath("$.data.records.length()").value(2));
            mvc.perform(get(PAGE).param("targetType", "USER").param("operatorId", "721").param("targetId", "722"))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].action").value("USER_DISABLE"));
            mvc.perform(get(PAGE).param("targetType", "ARTICLE").param("targetId", "32").param("action", "ARTICLE_APPROVE"))
                    .andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(get(PAGE).param("operatorName", "audit-admin").param("result", "DENIED"))
                    .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.records[0].resultCode").value(403));
            mvc.perform(get(PAGE).param("targetKey", "demo/main").param("result", "SUCCESS"))
                    .andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(get(PAGE).param("result", "UNKNOWN"))
                    .andExpect(jsonPath("$.data.total").value(1));
            String tomorrow = LocalDateTime.now().plusDays(1).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            mvc.perform(get(PAGE).param("startTime", tomorrow)).andExpect(jsonPath("$.data.total").value(0));
            sql.update("UPDATE user SET status = 1 WHERE id = 721");
            template.clearCache();
            mvc.perform(get(PAGE)).andExpect(status().isForbidden());
        } finally {
            UserContext.remove();
            transactions.rollback(transaction);
        }
    }

    private AdminAudit.Start start(String action, String type, List<AdminAudit.Target> targets) {
        return new AdminAudit.Start(UUID.randomUUID(), 721, "audit-admin", "127.0.0.1", action, type, targets);
    }

    private void record(MockMvc mvc, String action, String type, AdminAudit.Target target, AdminAudit.Result result,
                        int code) throws Exception {
        var event = start(action, type, List.of(target));
        submit(mvc, "start", event);
        submit(mvc, "finish", new AdminAudit.Finish(event.requestId(), result, code, null));
    }

    private void submit(MockMvc mvc, String stage, Object event) throws Exception {
        String payload = json.writeValueAsString(event);
        mvc.perform(post(AdminAudit.PATH + "/" + stage).contentType("application/json").content(payload)
                        .header(AdminAudit.SIGNATURE, InternalTokenUtil.generateSignature(
                                AdminAudit.signedPayload(stage, payload), SECRET)))
                .andExpect(status().isNoContent());
    }
}
