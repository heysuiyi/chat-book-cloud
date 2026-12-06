package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.putl.articleservice.mapper.ArticleAuthorTagRelMapper;
import com.putl.articleservice.mapper.ArticleSystemTagRelMapper;
import com.putl.articleservice.mapper.AuthorTagMapper;
import com.putl.articleservice.mapper.AuthorTagSystemTagMapMapper;
import com.putl.articleservice.mapper.SystemTagMapper;
import com.putl.articleservice.mapper.entity.AuthorTagDO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
}
