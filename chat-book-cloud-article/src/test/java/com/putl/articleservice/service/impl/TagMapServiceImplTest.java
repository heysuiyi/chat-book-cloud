package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.TagMapController;
import com.putl.articleservice.controller.dto.SystemTagSaveRequestDTO;
import com.putl.articleservice.mapper.ArticleAuthorTagRelMapper;
import com.putl.articleservice.mapper.ArticleSystemTagRelMapper;
import com.putl.articleservice.mapper.AuthorTagMapper;
import com.putl.articleservice.mapper.AuthorTagSystemTagMapMapper;
import com.putl.articleservice.mapper.ReaderTopicFollowMapper;
import com.putl.articleservice.mapper.SystemTagMapper;
import com.putl.articleservice.mapper.entity.AuthorTagDO;
import com.putl.articleservice.service.TagMapService;
import com.putl.articleservice.service.TagMapService.SyncResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TagMapServiceImplTest {

    @Test
    void mappingFilterDistinguishesMappedUnmappedAndAll() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AuthorTagMapper.class);
        var query = configuration.getMappedStatement(AuthorTagMapper.class.getName() + ".selectMappingPage");

        assertThat(query.getBoundSql(Map.of("mapped", true)).getSql()).containsPattern("AND\\s+EXISTS");
        assertThat(query.getBoundSql(Map.of("mapped", false)).getSql()).containsPattern("AND\\s+NOT\\s+EXISTS");
        assertThat(query.getBoundSql(Map.of()).getSql()).doesNotContain("EXISTS");
    }

    @Test
    void clearingAnAuthorsMappingStillResyncsArticlesWhenRequested() {
        var authors = mock(AuthorTagMapper.class);
        var mappings = mock(AuthorTagSystemTagMapMapper.class);
        var relations = mock(ArticleSystemTagRelMapper.class);
        var service = new TagMapServiceImpl(authors, mock(SystemTagMapper.class), mappings,
                mock(ArticleAuthorTagRelMapper.class), relations);
        when(authors.selectById(11)).thenReturn(AuthorTagDO.builder().id(11).build());

        service.updateMappings(11, List.of(), true);

        var operations = inOrder(mappings, relations);
        operations.verify(mappings).deleteByAuthorTagId(11);
        operations.verify(relations).deleteAutoByMappedAuthorTagIds(List.of(11));
        operations.verify(relations).insertAutoByMappedAuthorTagIds(List.of(11));
    }

    @Test
    void legacyMappingUpdateLeavesArticleSyncToItsCaller() {
        var authors = mock(AuthorTagMapper.class);
        var relations = mock(ArticleSystemTagRelMapper.class);
        var service = new TagMapServiceImpl(authors, mock(SystemTagMapper.class),
                mock(AuthorTagSystemTagMapMapper.class), mock(ArticleAuthorTagRelMapper.class), relations);
        when(authors.selectById(11)).thenReturn(AuthorTagDO.builder().id(11).build());

        service.updateMappings(11, List.of(), false);

        verifyNoInteractions(relations);
    }

    @Test
    void batchApplyEndpointReturnsRelationCounts() throws Exception {
        var service = mock(TagMapService.class);
        when(service.batchApply(List.of(11, 12))).thenReturn(new SyncResult(4, 3));
        var mvc = MockMvcBuilders.standaloneSetup(new TagMapController(service)).build();
        mvc.perform(post("/article/tag-map/batch-apply")
                        .contentType("application/json")
                        .content("{\"authorTagIds\":[11,12]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.removedRelations").value(4))
                .andExpect(jsonPath("$.data.rebuiltRelations").value(3));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ARTICLE_TAG_SYNC_MYSQL_URL", matches = ".+")
    void batchSyncReportsRebuiltRelationsAndPreservesManualTags() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_TAG_SYNC_MYSQL_URL"),
                System.getenv("ARTICLE_TAG_SYNC_MYSQL_USER"), System.getenv("ARTICLE_TAG_SYNC_MYSQL_PASSWORD"));
        var sessionFactory = new MybatisSqlSessionFactoryBean();
        sessionFactory.setDataSource(dataSource);
        sessionFactory.setConfiguration(new MybatisConfiguration());
        var sessions = sessionFactory.getObject();
        sessions.getConfiguration().addMapper(ArticleSystemTagRelMapper.class);
        var relations = new SqlSessionTemplate(sessions).getMapper(ArticleSystemTagRelMapper.class);
        var service = new TagMapServiceImpl(mock(AuthorTagMapper.class), mock(SystemTagMapper.class),
                mock(AuthorTagSystemTagMapMapper.class), mock(ArticleAuthorTagRelMapper.class), relations);
        var sql = new JdbcTemplate(dataSource);
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            sql.update("INSERT INTO article (id, user_id) VALUES (-1301, 42), (-1302, 42)");
            sql.update("""
                    INSERT INTO author_tag (id, name, normalized_name)
                    VALUES (-1301, '开发', '开发'), (-1302, '测试', '测试'), (-1303, '空标签', '空标签')
                    """);
            sql.update("""
                    INSERT INTO system_tag (id, name, code, dimension, status) VALUES
                    (-1301, '规则新关联', 'SYNC_TEST_RULE', 'topic', 'ACTIVE'),
                    (-1302, '手工关联', 'SYNC_TEST_MANUAL', 'topic', 'ACTIVE'),
                    (-1303, '旧关联', 'SYNC_TEST_OLD', 'topic', 'DISABLED')
                    """);
            sql.update("""
                    INSERT INTO article_author_tag_rel (article_id, author_tag_id)
                    VALUES (-1301, -1301), (-1301, -1302)
                    """);
            sql.update("""
                    INSERT INTO author_tag_system_tag_map (author_tag_id, system_tag_id)
                    VALUES (-1301, -1301), (-1302, -1301), (-1302, -1302), (-1302, -1303)
                    """);
            sql.update("""
                    INSERT INTO article_system_tag_rel (article_id, system_tag_id, source)
                    VALUES (-1301, -1303, 'RULE'), (-1301, -1302, 'ADMIN'), (-1302, -1303, 'RULE')
                    """);

            assertThat(service.batchApply(List.of(-1301, -1302, -1301))).isEqualTo(new SyncResult(1, 1));
            assertThat(service.batchApply(List.of(-1301, -1302))).isEqualTo(new SyncResult(1, 1));
            assertThat(service.batchApply(List.of(-1303))).isEqualTo(new SyncResult(0, 0));
            assertThat(sql.queryForList("""
                    SELECT CONCAT(article_id, ':', system_tag_id, ':', source)
                    FROM article_system_tag_rel WHERE article_id IN (-1301, -1302)
                    """, String.class)).containsExactlyInAnyOrder("-1301:-1301:RULE", "-1301:-1302:ADMIN", "-1302:-1303:RULE");
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ARTICLE_TAG_SYNC_MYSQL_URL", matches = ".+")
    void reactivatingPlatformTagRestoresItsMissingLinksAfterAnInactiveSync() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_TAG_SYNC_MYSQL_URL"),
                System.getenv("ARTICLE_TAG_SYNC_MYSQL_USER"), System.getenv("ARTICLE_TAG_SYNC_MYSQL_PASSWORD"));
        var sessionFactory = new MybatisSqlSessionFactoryBean();
        sessionFactory.setDataSource(dataSource);
        sessionFactory.setConfiguration(new MybatisConfiguration());
        var sessions = sessionFactory.getObject();
        sessions.getConfiguration().addMapper(ArticleSystemTagRelMapper.class);
        sessions.getConfiguration().addMapper(AuthorTagSystemTagMapMapper.class);
        sessions.getConfiguration().addMapper(SystemTagMapper.class);
        sessions.getConfiguration().addMapper(ReaderTopicFollowMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var relations = template.getMapper(ArticleSystemTagRelMapper.class);
        var mappings = template.getMapper(AuthorTagSystemTagMapMapper.class);
        var tags = template.getMapper(SystemTagMapper.class);
        var following = template.getMapper(ReaderTopicFollowMapper.class);
        var tagService = new SystemTagServiceImpl(tags, relations, mappings);
        var mappingService = new TagMapServiceImpl(mock(AuthorTagMapper.class), tags, mappings,
                mock(ArticleAuthorTagRelMapper.class), relations);
        var sql = new JdbcTemplate(dataSource);
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            sql.update("INSERT INTO article (id, user_id) VALUES (-1401, 42), (-1402, 42)");
            sql.update("""
                    INSERT INTO author_tag (id, name, normalized_name)
                    VALUES (-1401, '平台生命周期', '平台生命周期')
                    """);
            sql.update("""
                    INSERT INTO system_tag (id, name, code, dimension)
                    VALUES (-1401, '编辑主题', 'TAG_LIFECYCLE_TEST', 'topic'),
                           (-1402, '其他主题', 'OTHER_TAG_TEST', 'topic')
                    """);
            sql.update("""
                    INSERT INTO article_author_tag_rel (article_id, author_tag_id)
                    VALUES (-1401, -1401), (-1402, -1401)
                    """);
            sql.update("INSERT INTO author_tag_system_tag_map (author_tag_id, system_tag_id) VALUES (-1401, -1401)");
            sql.update("""
                    INSERT INTO article_system_tag_rel (article_id, system_tag_id, source)
                    VALUES (-1401, -1401, 'RULE'), (-1402, -1401, 'ADMIN'), (-1401, -1402, 'ADMIN')
                    """);
            following.add(87, -1401);

            var request = new SystemTagSaveRequestDTO();
            request.setId(-1401);
            request.setName("编辑主题");
            request.setCode("TAG_LIFECYCLE_TEST");
            request.setDimension("topic");
            request.setStatus("DISABLED");
            tagService.update(request);
            assertThat(following.listActive(87)).isEmpty();
            assertThat(mappingService.batchApply(List.of(-1401))).isEqualTo(new SyncResult(1, 0));
            assertThat(tagService.getArticleSystemTags(-1401)).containsExactly("其他主题");

            request.setStatus("ACTIVE");
            tagService.update(request);
            tagService.update(request);
            assertThat(tagService.getArticleSystemTags(-1401)).containsExactlyInAnyOrder("编辑主题", "其他主题");
            assertThat(following.listActive(87)).hasSize(1);
            assertThat(sql.queryForObject("""
                    SELECT source FROM article_system_tag_rel WHERE article_id = -1402 AND system_tag_id = -1401
                    """, String.class)).isEqualTo("ADMIN");

            tagService.delete(-1401);
            assertThat(tagService.getArticleSystemTags(-1401)).containsExactly("其他主题");
            assertThat(following.listActive(87)).isEmpty();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM article_reader_topic_follow WHERE system_tag_id = -1401",
                    Integer.class)).isZero();
        });
    }
}
